package gg.litestrike.game;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;


import net.kyori.adventure.audience.Audience;

import net.kyori.adventure.title.Title;
import net.kyori.adventure.text.format.NamedTextColor;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.Component.translatable;

public class QueueSystem {
	public static QueueScoreboard qsb;
	private static MapData queue_map;

	public QueueSystem() {
		qsb = new QueueScoreboard();

		new BukkitRunnable() {
			int countdown = 11;

			@Override
			public void run() {
				qsb.update_player_count();

				Litestrike ls = Litestrike.getInstance();
				List<Player> waiting = waiting_players();
				int in_que = waiting.size();
				if (ls.map_registry.find_free_map() == null) {
					if (countdown != 11) {
						Audience.audience(waiting)
								.sendMessage(text("Stopped Countdown, all maps are currently in use.").color(Litestrike.YELLOW));
					}
					countdown = 11;
					return;
				}
				if (in_que < ls.gameConfig.playersToStart
						|| in_que % 2 != 0
						|| waiting.isEmpty()) {
					if (countdown != 11) {
						Audience.audience(waiting)
								.sendMessage(text("Stopped Countdown, wrong number of players.").color(Litestrike.YELLOW));
					}
					countdown = 11;
					return;
				}

				if (in_que >= ls.gameConfig.playerCap) {
					countdown = 11;
					start_game();
					return;
				}

				countdown -= 1;
				count_down_animation(countdown, waiting);

				if (countdown == 0) {
					countdown = 11;
					start_game();
				}
			}
		}.runTaskTimer(Litestrike.getInstance(), 1, 20);

	}

	public static List<Player> waiting_players() {
		List<Player> waiting = new ArrayList<>();
		Litestrike ls = Litestrike.getInstance();
		for (Player p : Bukkit.getOnlinePlayers()) {
			if (ls.game_of(p) == null) {
				waiting.add(p);
			}
		}
		return waiting;
	}

	public static void move_waiting_players_to_queue_map() {
		MapData target = Litestrike.getInstance().map_registry.find_free_map();
		if (target == queue_map) {
			return;
		}
		queue_map = target;
		if (target == null) {
			return;
		}
		for (Player p : waiting_players()) {
			p.teleport(target.get_queue_spawn(target.world));
		}
	}

	public static boolean start_game() {
		Litestrike ls = Litestrike.getInstance();
		List<Player> roster = waiting_players();
		if (roster.isEmpty()) {
			return false;
		}

		MapData map = ls.map_registry.find_free_map();
		if (map == null) {
			return false;
		}

		ls.games.add(new GameController(map, roster));
		// the ranked flag is per game; reset so a later game without a fresh proxy message defaults to casual
		ls.ranked = false;
		move_waiting_players_to_queue_map();
		Bukkit.getLogger().info("A GAME is starting!");
		SoundEffects.game_start(Audience.audience(roster));

		for (Player p : roster) {
			p.getInventory().clear();
		}

		// signals that the game has started to the proxy, including the roster UUIDs for rejoin tracking
		String rosterUuids = String.join(",", roster.stream().map(p -> p.getUniqueId().toString()).toList());
		ls.sendPluginMessage("crystalized:main", "start_game", rosterUuids);

		ls.party_manager.remove_players(roster);
		return true;
	}

	public static int people_in_que() {
		return waiting_players().size();
	}

	// plays every second while the game is counting down to start
	private void count_down_animation(int i, List<Player> waiting) {
		Audience players = Audience.audience(waiting);
		switch (i) {
			case 0:
				players.playSound(SoundEffects.start_game_sound());
				break;
			case 3:
				players.showTitle(Title.title(text("Starting in:").color(NamedTextColor.GREEN),
						text("3").color(NamedTextColor.RED)
								.append(text(" 2 1").color(NamedTextColor.GRAY))));
				SoundEffects.countdown_beep(players);
				break;
			case 2:
				players.showTitle(Title.title(text("Starting in:").color(NamedTextColor.GREEN),
						text("3").color(NamedTextColor.GRAY)
								.append(text(" 2").color(NamedTextColor.RED))
								.append(text(" 1").color(NamedTextColor.GRAY))));
				SoundEffects.countdown_beep(players);
				break;
			case 1:
				players.showTitle(
						Title.title(text("Starting in:").color(NamedTextColor.GREEN), text("3 2 ").color(NamedTextColor.GRAY)
								.append(text("1").color(NamedTextColor.RED))));
				SoundEffects.countdown_beep(players);
				break;
			case 10:
			case 5:
				players.sendMessage(
						(translatable("crystalized.game.litestrike.start1")
								.append(text("" + i))
								.append(translatable("crystalized.game.litestrike.start2")))
								.color(Litestrike.YELLOW));
		}
	};
}
