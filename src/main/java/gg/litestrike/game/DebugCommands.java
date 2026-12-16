package gg.litestrike.game;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

public class DebugCommands {

	public static CompletableFuture<Suggestions> suggestMatching(SuggestionsBuilder builder, Collection<String> options) {
		String remaining = builder.getRemaining().toLowerCase();
		for (String option : options) {
			if (option.toLowerCase().startsWith(remaining)) {
				builder.suggest(option);
			}
		}
		return builder.buildFuture();
	}

	public LiteralArgumentBuilder<CommandSourceStack> build(LiteralArgumentBuilder<CommandSourceStack>... extraChildren) {
		// everything but "maps" changes game state, so those stay admin-gated.
		// "maps" is purely informational and open to everyone.
		LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("litestrike")
				.then(buildMaps())
				.then(adminCommand(buildMapdata()))
				.then(adminCommand(buildForceStart()))
				.then(adminCommand(buildPlayerInfo()))
				.then(adminCommand(buildKillsound()))
				.then(adminCommand(buildSetMap()))
				.then(adminCommand(buildMap()))
				.then(adminCommand(buildModifyMap()));
		for (LiteralArgumentBuilder<CommandSourceStack> child : extraChildren) {
			root.then(child);
		}
		return root;
	}

	private LiteralArgumentBuilder<CommandSourceStack> adminCommand(LiteralArgumentBuilder<CommandSourceStack> node) {
		return node.requires(source -> source.getSender().hasPermission("litestrike.command.game"));
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildMapdata() {
		return Commands.literal("mapdata")
				.executes(this::run_mapdata)
				.then(Commands.argument("action", StringArgumentType.word())
						.suggests((context, builder) -> suggestMatching(builder, List.of("open")))
						.executes(this::run_mapdata_action));
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildForceStart() {
		return Commands.literal("force_start")
				.executes(this::run_force_start);
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildPlayerInfo() {
		return Commands.literal("player_info")
				.then(Commands.argument("player", StringArgumentType.word())
						.suggests((context, builder) -> suggestMatching(builder,
								Bukkit.getOnlinePlayers().stream().map(Player::getName).toList()))
								.executes(this::run_player_info));
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildKillsound() {
		return Commands.literal("killsound")
				.executes(this::run_killsound_all)
				.then(Commands.argument("level", StringArgumentType.word())
						.suggests((context, builder) -> suggestMatching(builder,
								List.of("1", "2", "3", "4", "5", "all")))
						.executes(this::run_killsound));
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildSetMap() {
		return Commands.literal("setmap")
				.then(Commands.argument("world", StringArgumentType.word())
						.suggests((context, builder) -> suggestMatching(builder,
								Litestrike.getInstance().map_registry.maps().stream()
										.map(md -> md.world.getName()).toList()))
						.executes(this::run_setmap));
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildMaps() {
		return Commands.literal("maps")
				.executes(this::run_maps);
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildMap() {
		return Commands.literal("map")
				.then(Commands.argument("world", StringArgumentType.word())
						.suggests((context, builder) -> suggestMatching(builder,
								Litestrike.getInstance().map_registry.maps().stream()
										.map(md -> md.world.getName()).toList()))
						.then(Commands.argument("state", StringArgumentType.word())
								.suggests((context, builder) -> suggestMatching(builder,
										List.of("enable", "disable")))
								.executes(this::run_map_state)));
	}

	public LiteralArgumentBuilder<CommandSourceStack> buildModifyMap() {
		return Commands.literal("modifymap")
				.then(Commands.argument("state", StringArgumentType.word())
						.suggests((context, builder) -> suggestMatching(builder,
								List.of("enable", "disable")))
						.executes(this::run_modify_map));
	}

	private int run_modify_map(CommandContext<CommandSourceStack> context) {
		CommandSender commandSender = context.getSource().getSender();
		String state = context.getArgument("state", String.class);
		MapData md = Litestrike.getInstance().map_registry.active();
		switch (state) {
			case "enable" -> {
				md.modify_map_enabled = true;
				commandSender.sendMessage("Map modification enabled for \"" + md.map_name + "\": block breaking, container "
						+ "use, and damage to non-player entities (armor stands, paintings, ...) are "
						+ "allowed until the next game starts on that map or you run /litestrike modifymap disable.");
			}
			case "disable" -> {
				md.modify_map_enabled = false;
				commandSender.sendMessage("Map modification disabled for \"" + md.map_name + "\": block breaking, container "
						+ "use, and entity damage are protected again.");
			}
			default -> {
				commandSender.sendMessage("Expected 'enable' or 'disable', got: " + state);
				return 0;
			}
		}
		return Command.SINGLE_SUCCESS;
	}

	private int run_force_start(CommandContext<CommandSourceStack> context) {
		if (!QueueSystem.start_game()) {
			context.getSource().getSender().sendMessage(
					"Cannot start: a game is already running or nobody is online.");
			return 0;
		}
		Bukkit.getServer().sendMessage(Component.text("Force starting the GAME!!!"));
		return Command.SINGLE_SUCCESS;
	}

	private int run_mapdata(CommandContext<CommandSourceStack> context) {
		for (MapData md : Litestrike.getInstance().map_registry.maps()) {
			context.getSource().getSender().sendMessage(md.toString());
		}
		return Command.SINGLE_SUCCESS;
	}

	private int run_mapdata_action(CommandContext<CommandSourceStack> context) {
		CommandSender commandSender = context.getSource().getSender();
		// door actions act on the active map
		MapData md = Litestrike.getInstance().map_registry.active();

		commandSender.sendMessage(md.toString());

		if (context.getArgument("action", String.class).equals("open")) {
			if (md.map_features == null || md.map_features.bigDoor == null) {
				commandSender.sendMessage("Map " + md.map_name + " has no big_door feature");
				return Command.SINGLE_SUCCESS;
			}
			md.map_features.bigDoor.open_door();
		} else {
			if (md.map_features == null || md.map_features.bigDoor == null) {
				commandSender.sendMessage("Map " + md.map_name + " has no big_door feature");
				return Command.SINGLE_SUCCESS;
			}
			md.map_features.bigDoor.regenerate_door();
		}

		return Command.SINGLE_SUCCESS;
	}

	private int run_setmap(CommandContext<CommandSourceStack> context) {
		CommandSender commandSender = context.getSource().getSender();
		String world = context.getArgument("world", String.class);
		MapData md = Litestrike.getInstance().map_registry.byName(world);
		if (md == null) {
			commandSender.sendMessage("No litestrike map is registered in world " + world);
			return 0;
		}
		Litestrike ls = Litestrike.getInstance();
		ls.map_registry.setActive(md);
		if (ls.games.isEmpty()) {
			for (Player p : Bukkit.getOnlinePlayers()) {
				p.teleport(md.get_queue_spawn(md.world));
			}
		}
		commandSender.sendMessage("Map " + md.map_name + " (world " + world + ") is now active, the next game runs on it");
		return Command.SINGLE_SUCCESS;
	}

	private int run_maps(CommandContext<CommandSourceStack> context) {
		CommandSender commandSender = context.getSource().getSender();
		MapRegistry registry = Litestrike.getInstance().map_registry;
		commandSender.sendMessage(Component.empty());
		for (MapData md : registry.maps()) {
			String line = (md.enabled ? "[enabled] " : "[disabled] ")
					+ md.world.getName() + " -> \"" + md.map_name + "\"";
			if (registry.active() == md) {
				line += " (active)";
			}
			if (Litestrike.getInstance().game_in(md.world) != null) {
				line += " (in use)";
			}
			if (md.modify_map_enabled) {
				line += " (modify enabled)";
			}
			commandSender.sendMessage(
					Component.text(line, md.enabled ? NamedTextColor.GREEN : NamedTextColor.RED));
		}
		commandSender.sendMessage(Component.empty());
		return Command.SINGLE_SUCCESS;
	}

	private int run_map_state(CommandContext<CommandSourceStack> context) {
		CommandSender commandSender = context.getSource().getSender();
		String world = context.getArgument("world", String.class);
		String state = context.getArgument("state", String.class);
		if (!state.equals("enable") && !state.equals("disable")) {
			commandSender.sendMessage("Expected 'enable' or 'disable', got: " + state);
			return 0;
		}
		MapRegistry registry = Litestrike.getInstance().map_registry;
		MapData md = registry.byName(world);
		if (md == null) {
			commandSender.sendMessage("No litestrike map is registered in world " + world);
			return 0;
		}
		boolean enable = state.equals("enable");
		if (md.enabled == enable) {
			commandSender.sendMessage("Map \"" + md.map_name + "\" (world " + world + ") is already " + state + "d");
			return Command.SINGLE_SUCCESS;
		}
		md.enabled = enable;
		String reply = "Map \"" + md.map_name + "\" (world " + world + ") is now "
				+ (enable ? "enabled and in the rotation" : "disabled and out of the rotation");
		if (!enable && registry.active() == md && Litestrike.getInstance().games.isEmpty()) {
			registry.selectNext();
			MapData next = registry.active();
			reply += ". The next game runs on \"" + next.map_name + "\" (world " + next.world.getName() + ")";
			if (next != md) {
				for (Player p : List.copyOf(md.world.getPlayers())) {
					p.teleport(next.get_queue_spawn(next.world));
				}
			}
		}
		commandSender.sendMessage(reply);
		return Command.SINGLE_SUCCESS;
	}

	private int run_player_info(CommandContext<CommandSourceStack> context) {
		CommandSender commandSender = context.getSource().getSender();

		String party_info = Litestrike.getInstance().party_manager.print_partys();
		Audience.audience(Bukkit.getOnlinePlayers()).sendMessage(Component.text(party_info));
		try {
			Player p = Bukkit.getPlayer(context.getArgument("player", String.class));
			GameController gc = p != null ? Litestrike.getInstance().game_of(p) : null;
			if (gc == null) {
				commandSender.sendMessage("Error, can only get player_data if a game is currently running.");
				return Command.SINGLE_SUCCESS;
			}
			PlayerData pd = gc.playerDataManager.get(p);

			commandSender.sendMessage(pd.toString());
		} catch (Exception e) {
			Bukkit.getLogger().log(Level.SEVERE, "Error running the /player_info command\n" + e);
			commandSender.sendMessage("Error running /player_info, see console. Usage: /player_info <player_name>");
		}
		return Command.SINGLE_SUCCESS;

	}

	private int run_killsound(CommandContext<CommandSourceStack> context) {
		String level = context.getArgument("level", String.class);
		if (level.equals("all")) {
			return run_killsound_all(context);
		}
		try {
			SoundEffects.killStreakSound(Audience.audience(context.getSource().getSender()),
					Integer.parseInt(level));
		} catch (NumberFormatException e) {
			context.getSource().getSender().sendMessage(Component.text("Usage: /litestrike killsound [1|2|3|4|5|all]"));
		}
		return Command.SINGLE_SUCCESS;
	}

	private int run_killsound_all(CommandContext<CommandSourceStack> context) {
		Audience audience = Audience.audience(context.getSource().getSender());
		for (int level = 1; level <= 5; level++) {
			int streak = level;
			new BukkitRunnable() {
				@Override
				public void run() {
					SoundEffects.killStreakSound(audience, streak);
				}
			}.runTaskLater(Litestrike.getInstance(), (streak - 1) * 20);
		}
		return Command.SINGLE_SUCCESS;
	}
}
