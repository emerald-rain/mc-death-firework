package deathfirework;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Launches a harmless firework with a custom particle trail where a player dies. */
public class DeathFirework implements ModInitializer {

	// Config file format (config/death-firework.json). Written with defaults on first run.
	record Star(String shape, List<String> colors, List<String> fadeColors, boolean trail, boolean twinkle) {}
	record Dust(boolean enabled, String fromColor, String toColor, float scale, int count, double spread) {}
	record Particles(boolean enabled, int count, double spread, double speed) {}

	static class Config {
		boolean enabled = true;
		int flightDuration = 3;
		List<Star> explosions = List.of(
				new Star("large_ball", List.of("#FF0000", "#FF4500"), List.of("#660000"), true, true),
				new Star("star", List.of("#FF8080"), List.of("#8B0000"), true, false));
		Dust dust = new Dust(true, "#FF4000", "#660000", 2.0f, 10, 0.15);
		Particles flame = new Particles(true, 3, 0.1, 0.02);
		Particles smoke = new Particles(true, 1, 0.05, 0.01);
		// Chat message on launch. Placeholders: {player} {x} {y} {z} {dimension}; § color codes allowed.
		boolean announce = true;
		String announceMessage = "§6✹ §7Firework over §f{x}, {y}, {z} §c({dimension})";
	}

	/** Rockets launched by this mod: they deal no damage and get the trail. */
	static final Set<Entity> ROCKETS = new HashSet<>();
	static Config config;
	static Fireworks fireworks;
	static DustColorTransitionOptions dust;

	@Override
	public void onInitialize() {
		loadConfig(FabricLoader.getInstance().getConfigDir().resolve("death-firework.json"));

		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (!config.enabled || !(entity instanceof ServerPlayer player)) return;
			ItemStack stack = new ItemStack(Items.FIREWORK_ROCKET);
			stack.set(DataComponents.FIREWORKS, fireworks);
			// Slightly above the death position so the rocket does not clip into the ground.
			Entity rocket = new FireworkRocketEntity(player.level(), player.getX(), player.getY() + 0.5, player.getZ(), stack);
			if (!player.level().addFreshEntity(rocket)) return;
			ROCKETS.add(rocket);
			if (config.announce) announce(player);
		});

		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> !ROCKETS.contains(source.getDirectEntity()));

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			ROCKETS.removeIf(Entity::isRemoved);
			for (Entity rocket : ROCKETS) {
				ServerLevel level = (ServerLevel) rocket.level();
				if (config.dust.enabled()) emit(level, rocket, dust, config.dust.count(), config.dust.spread(), 0);
				emit(level, rocket, ParticleTypes.FLAME, config.flame);
				emit(level, rocket, ParticleTypes.CAMPFIRE_COSY_SMOKE, config.smoke);
			}
		});
	}

	static void loadConfig(Path path) {
		Gson gson = new GsonBuilder().setPrettyPrinting().create();
		try {
			if (Files.exists(path)) {
				config = gson.fromJson(Files.readString(path), Config.class);
			} else {
				Files.writeString(path, gson.toJson(config = new Config()));
			}
			parse();
		} catch (Exception e) {
			LoggerFactory.getLogger("death-firework").error("Invalid config {}, using defaults: {}", path, e.toString());
			config = new Config();
			parse();
		}
	}

	/** Builds game objects from the config; throws on invalid values. */
	static void parse() {
		fireworks = new Fireworks(config.flightDuration, config.explosions.stream().map(s -> new FireworkExplosion(
				FireworkExplosion.Shape.valueOf(s.shape().toUpperCase(Locale.ROOT)),
				new IntArrayList(s.colors().stream().mapToInt(DeathFirework::rgb).toArray()),
				new IntArrayList(s.fadeColors().stream().mapToInt(DeathFirework::rgb).toArray()),
				s.trail(), s.twinkle())).toList());
		dust = new DustColorTransitionOptions(rgb(config.dust.fromColor()), rgb(config.dust.toColor()), config.dust.scale());
	}

	static void announce(ServerPlayer player) {
		BlockPos pos = player.blockPosition();
		String text = config.announceMessage
				.replace("{player}", player.getName().getString())
				.replace("{x}", String.valueOf(pos.getX()))
				.replace("{y}", String.valueOf(pos.getY()))
				.replace("{z}", String.valueOf(pos.getZ()))
				.replace("{dimension}", player.level().dimension().identifier().getPath());
		player.level().getServer().getPlayerList().broadcastSystemMessage(Component.literal(text), false);
	}

	static int rgb(String hex) {
		return Integer.parseInt(hex.replace("#", ""), 16);
	}

	static void emit(ServerLevel level, Entity at, ParticleOptions particle, Particles p) {
		if (p.enabled() && p.count() > 0) emit(level, at, particle, p.count(), p.spread(), p.speed());
	}

	/** Same as {@code /particle <type> ~ ~ ~ <spread> <spread> <spread> <speed> <count> force}. */
	static void emit(ServerLevel level, Entity at, ParticleOptions particle, int count, double spread, double speed) {
		level.sendParticles(particle, true, false, at.getX(), at.getY(), at.getZ(), count, spread, spread, spread, speed);
	}
}
