package gg.litestrike.game;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.WorldCreator;

public class MapRegistry {
	private static final Set<String> DEFAULT_ENABLED_MAPS = Set.of("portside", "zero", "cs_ancient");

	private final List<MapData> maps = new ArrayList<>();
	private int map_cursor = 0;

	public MapRegistry() {
		for (World w : Bukkit.getWorlds()) {
			if (hasMapConfig(w.getWorldFolder())) {
				register(w, w.getName());
			}
		}

		File map_folder_root = Bukkit.getWorlds().get(0).getWorldFolder().getParentFile();
		File[] map_folders = map_folder_root.listFiles();
		if (map_folders != null) {
			Arrays.sort(map_folders, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
			for (File dir : map_folders) {
				if (!dir.isDirectory() || !hasMapConfig(dir) || isRegisteredAlready(dir)) {
					continue;
				}
				try {
					register(Bukkit.createWorld(WorldCreator.name(dir.getName())), dir.getName());
				} catch (IllegalArgumentException e) {
					Bukkit.getLogger().log(Level.SEVERE,
							"[Litestrike] could not load map world " + dir.getName() + ", skipping it", e);
				}
			}
		}

		if (maps.isEmpty()) {
			Bukkit.getLogger().log(Level.SEVERE, "Could not load any map configuration file!");
			Bukkit.getLogger().log(Level.SEVERE, "The Plugin will be disabled!");
			Bukkit.getPluginManager().disablePlugin(Litestrike.getInstance());
			throw new RuntimeException("no litestrike map config could be loaded");
		}

		for (MapData md : maps) {
			World w = md.world;
			w.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION, false);
			w.setGameRule(GameRules.SHOW_DEATH_MESSAGES, false);
			w.setGameRule(GameRules.SPAWN_PHANTOMS, false);
			w.setGameRule(GameRules.SPAWN_MOBS, false);
			w.setGameRule(GameRules.MOB_GRIEFING, false);
			w.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
			w.setGameRule(GameRules.RANDOM_TICK_SPEED, 0);
			w.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
			w.setGameRule(GameRules.LOCATOR_BAR, false);

			for (Chunk c : w.getLoadedChunks()) {
				md.check_chunk(c);
			}
		}

		if (!active().enabled) {
			selectNext();
			if (!active().enabled) {
				Bukkit.getLogger().warning("[Litestrike] no default-enabled map is present; keeping the current map");
			}
		}
	}

	private void register(World w, String name) {
		if (w == null) {
			Bukkit.getLogger().log(Level.SEVERE, "[Litestrike] could not load map world " + name + ", skipping it");
			return;
		}
		for (MapData existing : maps) {
			if (existing.world == w) {
				return;
			}
		}
		try {
			MapData md = new MapData(w);
			md.enabled = DEFAULT_ENABLED_MAPS.contains(md.map_name.toLowerCase(Locale.ROOT).trim());
			maps.add(md);
			Bukkit.getLogger().info("[Litestrike] registered map '" + md.map_name + "' in world " + w.getName());
		} catch (Exception e) {
			Bukkit.getLogger().log(Level.SEVERE,
					"[Litestrike] could not load the map config of world " + w.getName() + ", skipping this map!", e);
		}
	}

	private static boolean hasMapConfig(File worldFolder) {
		return new File(worldFolder, "map_config.json").isFile();
	}

	private boolean isRegisteredAlready(File dir) {
		for (MapData md : maps) {
			if (md.world.getWorldFolder().getAbsoluteFile().equals(dir.getAbsoluteFile())) {
				return true;
			}
		}
		return false;
	}

	public List<MapData> maps() {
		return maps;
	}

	public MapData byName(String world_name) {
		for (MapData md : maps) {
			if (md.world.getName().equals(world_name)) {
				return md;
			}
		}
		return null;
	}

	public MapData byWorld(World world) {
		for (MapData md : maps) {
			if (md.world == world) {
				return md;
			}
		}
		return null;
	}

	public MapData active() {
		return maps.get(map_cursor);
	}

	public void setActive(MapData md) {
		map_cursor = maps.indexOf(md);
	}

	// returns the next enabled map that is not currently hosting a game
	public MapData find_free_map() {
		for (int i = 0; i < maps.size(); i++) {
			MapData candidate = maps.get((map_cursor + i) % maps.size());
			if (candidate.enabled && !is_in_use(candidate)) {
				return candidate;
			}
		}
		return null;
	}

	public void selectNext() {
		for (int i = 1; i <= maps.size(); i++) {
			MapData candidate = maps.get((map_cursor + i) % maps.size());
			if (candidate.enabled && !is_in_use(candidate)) {
				setActive(candidate);
				return;
			}
		}
		// all maps are disabled or in use: keep the current one so the server never gets stuck
	}

	private boolean is_in_use(MapData md) {
		return Litestrike.getInstance() != null && Litestrike.getInstance().game_in(md.world) != null;
	}
}
