package gg.litestrike.game;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.EventManager;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;

import io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitRunnable;
import org.jetbrains.annotations.NotNull;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.jspecify.annotations.NonNull;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

enum Team {
	Placer,
	Breaker,
	Spectator,
}

public final class Litestrike extends JavaPlugin implements PluginMessageListener {

	public MapRegistry map_registry;
	public final List<GameController> games = new ArrayList<>();

	public BossBarDisplay bbd;

	public PartyManager party_manager = new PartyManager();

	public ManualTeams manual_teams;

	public GameConfig gameConfig;
	//made so it can be acssesed by action bar setters, so it doesn't overwrite the bomb planting, and defusing
	public BombListener bombListener;

	// constants for Placer and breaker text
	public static final Component PLACER_TEXT = Component.translatable("crystalized.game.litestrike.placers")
			.color(Teams.PLACER_RED)
			.decoration(TextDecoration.BOLD, true);
	public static final Component BREAKER_TEXT = Component.translatable("crystalized.game.litestrike.breakers")
			.color(Teams.BREAKER_GREEN)
			.decoration(TextDecoration.BOLD, true);

	public static final TextColor YELLOW = TextColor.color(0xfbea85);

	@Override
	public void onLoad(){
		PacketEvents.setAPI(SpigotPacketEventsBuilder.build(this));
		PacketEvents.getAPI().getSettings().reEncodeByDefault(false).checkForUpdates(true).bStats(false);
		PacketEvents.getAPI().load();
		EventManager events = PacketEvents.getAPI().getEventManager();
		events.registerListener(new ProtocolLibLib(), PacketListenerPriority.NORMAL);
	}

	@Override
	public void onEnable() {
		PacketEvents.getAPI().init();
		map_registry = new MapRegistry();
		this.getServer().getPluginManager().registerEvents(new PlayerListener(), this);
		this.getServer().getPluginManager().registerEvents(new DeathHandler(), this);
		this.getServer().getPluginManager().registerEvents(new ShopListener(), this);
		bombListener = new BombListener();
		this.getServer().getPluginManager().registerEvents(bombListener, this);
		this.getServer().getPluginManager().registerEvents(new Communicator(), this);

		// registers the border scanner and all listeners for map specific
		// features, once per map
		for (MapData md : map_registry.maps()) {
			this.getServer().getPluginManager().registerEvents(md, this);
			if (md.map_features != null) {
				md.map_features.register_listeners(this);
			}
		}

		saveResource("config.yml", false);
		saveResource("items.json", false);
		LSItem.shopItems.size();
		int configVersion;
		if (getConfig().getInt("version") != 1) {
			configVersion = getConfig().getInt("version");
			getLogger().log(Level.SEVERE,
					"Invalid Version, Please update your litestrike/config.yml file. Expecting 1 but found " + configVersion
							+ ". You may experience fatal issues.");
		}

		gameConfig = new GameConfig(getConfig());
		manual_teams = new ManualTeams(gameConfig);

		GameConfigCommand gcc = new GameConfigCommand(gameConfig);
		DebugCommands dc = new DebugCommands();
		this.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
			event.registrar().register(manual_teams.build().build(), "to set up teams manually", List.of());
			event.registrar().register(gcc.build().build(), "View and modify game settings", List.of());
			event.registrar().register(dc.build(manual_teams.build(), gcc.build()).build(), "Litestrike debug commands",
					List.of());
		});

		this.getServer().getMessenger().registerOutgoingPluginChannel(this, "crystalized:litestrike");
		this.getServer().getMessenger().registerIncomingPluginChannel(this, "crystalized:litestrike", this);
		this.getServer().getMessenger().registerOutgoingPluginChannel(this, "crystalized:main");
		this.getServer().getMessenger().registerIncomingPluginChannel(this, "crystalized:main", party_manager);
		this.getServer().getMessenger().registerIncomingPluginChannel(this, "crystalized:main", new QueueSystem());
		this.getServer().getMessenger().registerIncomingPluginChannel(this, "crystalized:main", this);
		this.getServer().getMessenger().registerOutgoingPluginChannel(this, "crystalized:essentials");

		bbd = new BossBarDisplay();

		LsDatabase.setup_databases();

		new BukkitRunnable() {
			@Override
			public void run() {
				Ranking.runDecaySweep(Instant.now().getEpochSecond(), false);
			}
		}.runTaskTimerAsynchronously(this, 20L, 20L * 60 * 60 * 6);

		teleportBackUp();
	}

	@Override
	public void onDisable() {
		PacketEvents.getAPI().terminate();
	}

	public static Litestrike getInstance() {
		return getPlugin(Litestrike.class);
	}

	public GameController game_in(World world) {
		for (GameController gc : games) {
			if (gc.map.world == world) {
				return gc;
			}
		}
		return null;
	}

	public GameController game_of(Player player) {
		for (GameController gc : games) {
			if (gc.teams.is_participant(player)) {
				return gc;
			}
		}
		return null;
	}

	@Deprecated
	public GameController game_controller() {
		if (games.size() > 1) {
			throw new IllegalStateException("game_controller() used with multiple games");
		}
		return games.isEmpty() ? null : games.get(0);
	}

	public void teleportBackUp() {
		new BukkitRunnable() {
			@Override
			public void run() {
				try {
					if (!games.isEmpty()) {
						return;
					}
					for (Player p : Bukkit.getOnlinePlayers()) {
						if (p.getY() < -64) {
							MapData md = map_registry.active();
							p.teleport(md.get_queue_spawn(md.world));
						}
					}
				} catch (Exception e) {
					Bukkit.getLogger().severe("stopped teleportBackUp method");
					cancel();
				}
			}
		}.runTaskTimer(this, 1, 20);
	}

	public void sendPluginMessage(@NonNull String channel, @NonNull String message) {
		ByteArrayDataOutput out = ByteStreams.newDataOutput();
		out.writeUTF(message);
		Bukkit.getServer().sendPluginMessage(this, channel, out.toByteArray());
	}

	@Override
	public void onPluginMessageReceived(@NotNull String channel, @NotNull Player player, byte @NotNull [] message) {
		if (!channel.equals("crystalized:main")) {
			return;
		}
		ByteArrayDataInput in = ByteStreams.newDataInput(message);
		String message1 = in.readUTF();
		if (message1.contains("ranked_on")) {
			this.gameConfig.ranked = true;
			Bukkit.getLogger().info("set ranked on");
		} else if (message1.contains("ranked_off")) {
			this.gameConfig.ranked = false;
			Bukkit.getLogger().info("set ranked off");
		}
	}
}
