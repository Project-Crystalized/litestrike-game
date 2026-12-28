package gg.litestrike.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import gg.crystalized.lobby.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import io.papermc.paper.entity.LookAnchor;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.Component.translatable;

// This will be created by something else, whenever there are 6+ people online
// and no game is currently going
public class GameController {
	public final Teams teams;
	public final BombListener bombListener;
	public final BossBarDisplay bbd;
	public final Communicator communicator;
	public final TabListController tabList;
	public final Map<UUID, BedrockScoreboard> bedrockScoreboards = new HashMap<>();
	public PlayerDataManager playerDataManager = new PlayerDataManager();
	public final MapData map;
	// snapshot of the server's ranked setting when this game starts
	public final boolean ranked;
	public Bomb bomb;

	public int round_number = 0;
	public RoundState round_state = RoundState.PreRound;
	private static final DamageSource VOID_DAMAGE_SOURCE = DamageSource.builder(DamageType.OUT_OF_WORLD).build();

	public List<Team> round_results = new ArrayList<Team>();
	public int placer_wins_amt = 0;
	public int breaker_wins_amt = 0;

	public HashMap<String, Shop> shopList = new HashMap<>();

	// the phase_timer starts counting up from the beginning of the round
	// after it reaches (15 * 20), the game is started. when the round winner is
	// determined its reset to 0 and counts until (5 * 20) for the postround time.
	// then the next round starts and it counts from 0 again
	public int phase_timer = 0;
	private int game_ticks = 0;
	private boolean round_start_sound_played = false;

	// the game_reference is printed in chat so that we can later search for the
	// number in the chat logs
	public final int game_reference = ThreadLocalRandom.current().nextInt(0, Integer.MAX_VALUE - 1);

	public enum RoundState {
		PreRound,
		Running,
		PostRound,
		GameFinished,
	}

	private enum RoundEndReason {
		BOMB_DETONATED("the bomb detonated"),
		BOMB_DEFUSED("the bomb was defused"),
		ALL_BREAKERS_ELIMINATED("all Breakers were eliminated"),
		TIME_RAN_OUT("time ran out"),
		ALL_PLACERS_ELIMINATED("all Placers were eliminated");

		private final String description;

		RoundEndReason(String description) {
			this.description = description;
		}

		public String description() {
			return description;
		}
	}

	private record RoundResult(Team winner, RoundEndReason reason) {
	}

	public GameController(MapData map, Collection<Player> roster) {
		this.map = map;
		this.ranked = Litestrike.getInstance().ranked;
		this.teams = new Teams(roster, this.ranked);
		this.bombListener = new BombListener(this);
		this.bbd = new BossBarDisplay(this);
		this.communicator = new Communicator(this);
		map.modify_map_enabled = false;
		Bukkit.getLogger().info("Starting game with game_id: " + game_reference + " on map " + map.map_name
				+ " (world " + map.world.getName() + ")");
		for (Player player : teams.get_all_players()) {
			playerDataManager.addPlayer(player);
		}
		//could be in team constructor as well, but then it will need to be duplicated for manual and non manual teams
		teams.updateTeamPDC();
		this.tabList = new TabListController(this);

		new BukkitRunnable() {
			@Override
			public void run() {
				for (Player player : teams.get_all_players()) {
					Shop s = new Shop(GameController.this, player);
					s.resetEquip();
					s.resetEquipCounters();
				}
				next_round();
			}
		}.runTaskLater(Litestrike.getInstance(), 1);

		// setup scoreboard and bossbar
		ScoreboardController.setup_scoreboard(this);
		bbd.showBossBar();

		// This just calls update_game_state() once every second
		new BukkitRunnable() {
			@Override
			public void run() {
				game_ticks++;
				if (game_ticks % 10 == 0) {
					check_death_barrier();
				}
				bombListener.tick();
				if (bomb instanceof PlacedBomb pb) {
					pb.tick();
				}
				communicator.tick();
				bbd.tick();
				if (game_ticks % 6 == 0) {
					ScoreboardController.render_bomb_display(GameController.this);
				}
				if (game_ticks % 20 == 0) {
					tabList.tick();
					ScoreboardController.tick_bedrock_scoreboards(GameController.this);
					playerDataManager.tick();
				}
				if (update_game_state()) {
					cancel();
				}
			}
		}.runTaskTimer(Litestrike.getInstance(), 20, 1);

	}

	// This is run every tick
	private boolean update_game_state() {
		phase_timer += 1;


		// if round_state is GameFinished then the podium is already running
		Team winner = check_if_podium_start();
		if (winner != null) {
			start_podium(winner);
		}

		// this is like a state-machine, it will check the current state, check a
		// condition, and
		// if the condition is met, call a method to advance to the next state
		switch (round_state) {
			case RoundState.PreRound: {
				int sound_tick = Math.max(1,
						Litestrike.getInstance().gameConfig.preRoundTime - SoundEffects.ROUND_START_SOUND_LEAD_TICKS);
				if (!round_start_sound_played && phase_timer >= sound_tick) {
					SoundEffects.round_start(Audience.audience(teams.get_participants()));
					round_start_sound_played = true;
				}
				if (phase_timer == Litestrike.getInstance().gameConfig.preRoundTime) {
					start_round();
				}
			}
				break;
			case RoundState.Running: {
				RoundResult result = determine_winner();
				if (result != null) {
					finish_round(result.winner(), result.reason());
				} else {
					announce_time_warning();
				}
			}
				break;
			case RoundState.PostRound: {
				if (phase_timer == Litestrike.getInstance().gameConfig.postRoundTime) {
					next_round();
				}
			}
				break;
			case RoundState.GameFinished: {
				if (phase_timer == Litestrike.getInstance().gameConfig.finishTime) {
					end_game();
					return true;
				}
			}
				break;
		}
		return false;
	}

	private void end_game() {
		for (Player p : teams.get_participants()) {
			p.kick();
		}
		Litestrike.getInstance().games.remove(this);
		bombListener.cleanup();
		bbd.cleanup();
		communicator.cleanup();
		bedrockScoreboards.clear();
		MapRegistry registry = Litestrike.getInstance().map_registry;
		if (registry.active() == map) {
			registry.selectNext();
		}
		QueueSystem.move_waiting_players_to_queue_map();
	}

	// Chat/sound warnings at 30, 20 and 10 seconds left on the round clock.
	// A placed bomb pauses the round clock, so the warnings are skipped then.
	private void announce_time_warning() {
		if (bomb instanceof PlacedBomb) {
			return;
		}
		int remaining = Litestrike.getInstance().gameConfig.runningTime - phase_timer;
		int secondsLeft;
		if (remaining == 30 * 20) {
			secondsLeft = 30;
		} else if (remaining == 20 * 20) {
			secondsLeft = 20;
		} else if (remaining == 10 * 20) {
			secondsLeft = 10;
		} else {
			return;
		}
		Audience audience = Audience.audience(teams.get_participants());
		audience.sendMessage(text(secondsLeft + " seconds left in the round!").color(Litestrike.YELLOW));
		SoundEffects.round_time_warning(audience, secondsLeft);
	}

	// this checks if the podium should start
	private Team check_if_podium_start() {

		// if round_state is GameFinished then podium is already started
		if (round_state == RoundState.GameFinished) {
			return null;
		}

		// if the enemy team is empty, or if the team has reached the required rounds,
		// win
		if (teams.get_placers().size() == 0 || breaker_wins_amt == Litestrike.getInstance().gameConfig.switchRound + 1) {
			return Team.Breaker;
		}
		if (teams.get_breakers().size() == 0 || placer_wins_amt == Litestrike.getInstance().gameConfig.switchRound + 1) {
			return Team.Placer;
		}

		// end if a team has reached the required wins
		return null;
	}

	// this is called when we switch from PreRound to Running
	private void start_round() {
		round_state = RoundState.Running;
		phase_timer = 0;

		// send messages to the teams
		if (round_number == 1) {
			Audience.audience(teams.get_placers()).sendMessage(text("\n")
					.append(translatable("crystalized.game.litestrike.tutorial.generic1")).color(Litestrike.YELLOW)
					.append(Litestrike.PLACER_TEXT)
					.append(text("\n"))
					.append(translatable("crystalized.game.litestrike.tutorial.placer1").color(Litestrike.YELLOW))
					.append(text("\n"))
					.append(translatable("crystalized.game.litestrike.tutorial.placer2").color(Litestrike.YELLOW))
					.append(text("\n")));
			Audience.audience(teams.get_breakers()).sendMessage(text("\n")
					.append(translatable("crystalized.game.litestrike.tutorial.generic1")).color(Litestrike.YELLOW)
					.append(Litestrike.BREAKER_TEXT)
					.append(text("\n"))
					.append(translatable("crystalized.game.litestrike.tutorial.breaker1").color(Litestrike.YELLOW))
					.append(text("\n"))
					.append(translatable("crystalized.game.litestrike.tutorial.breaker2").color(Litestrike.YELLOW))
					.append(text("\n")));
		}

		// remove the border
		map.lowerBorder(map.world);

		for (Player p : teams.get_all_players()) {
			Shop.removeShop(this, p);
			PlayerInventory inv = p.getInventory();

			// achievement shit, check if we can allow ls_onlyweapon achievement progress
			// for this round
			if (inv.getChestplate().getType().equals(Material.LEATHER_CHESTPLATE) &&
					!inv.contains(Material.GOLDEN_APPLE) && !inv.contains(Material.POTION)) {
				playerDataManager.get(p).eligibleForOnlyWeaponsAchievement = true;
			}
		}
	}

	// this is called when we switch from Running to PostRound
	private void finish_round(Team winner, RoundEndReason reason) {
		round_state = RoundState.PostRound;
		phase_timer = 0;
		round_results.add(winner);
		if (winner == Team.Placer) {
			placer_wins_amt += 1;
		} else {
			breaker_wins_amt += 1;
		}

		ScoreboardController.set_win_display(this);

		// remove arrows and items
		for (Entity e : map.world.getEntities()) {
			if (e instanceof Arrow || e instanceof Item || e instanceof SpectralArrow) {
				e.remove();
			}
		}

		// announce winner
		Component winner_component;
		if (winner == Team.Placer) {
			winner_component = Litestrike.PLACER_TEXT;
			Bukkit.getLogger().info("The Placer Team won round " + round_number);
		} else {
			winner_component = Litestrike.BREAKER_TEXT;
			Bukkit.getLogger().info("The Breaker Team won round " + round_number);
		}
		Audience audience = Audience.audience(teams.get_participants());
		audience.sendMessage(text("\nᴛʜᴇ ").color(Litestrike.YELLOW).append(winner_component)
				.append(text(" ᴛᴇᴀᴍ ᴡᴏɴ ʀᴏᴜɴᴅ ").color(Litestrike.YELLOW)).append(text(round_number))
				.append(text("!\n").color(Litestrike.YELLOW)));
		audience.sendMessage(text("Round ended: ").color(NamedTextColor.GRAY)
				.append(text(reason.description()).color(Litestrike.YELLOW)));
		Bukkit.getLogger().info("Round " + round_number + " ended: " + reason.description());

		// chat section listing everyone still alive at the end of the round with their health
		List<Player> alive_players = new ArrayList<>(teams.get_alive_placers());
		alive_players.addAll(teams.get_alive_breakers());
		if (!alive_players.isEmpty()) {
			Component alive_msg = text("-----------------------------\n").color(NamedTextColor.GOLD)
					.append(text(" ᴀʟɪᴠᴇ ᴘʟᴀʏᴇʀs:").color(Litestrike.YELLOW));
			for (Player p : alive_players) {
				alive_msg = alive_msg.append(text("\n ").color(Litestrike.YELLOW))
						.append(text(p.getName()).color(teams.get_team_color(teams.get_team(p))))
						.append(text(": ").color(NamedTextColor.GRAY))
						.append(text("%.2f".formatted(p.getHealth())).color(NamedTextColor.WHITE));
			}
			alive_msg = alive_msg.append(text("\n-----------------------------").color(NamedTextColor.GOLD));
			Audience.audience(teams.get_participants()).sendMessage(alive_msg);
		}

		// achievement shit, ls_lastalive achievement
		try {
			List<Player> alivePlacers = teams.get_alive_placers();
			if (alivePlacers.size() == 1 && winner.equals(Team.Placer)) {
				Achievement.getAchievement("ls_lastalive", alivePlacers.getFirst()).setProgress(100);
			}
			List<Player> aliveBreakers = teams.get_alive_breakers();
			if (aliveBreakers.size() == 1 && winner.equals(Team.Breaker)) {
				Achievement.getAchievement("ls_lastalive", aliveBreakers.getFirst()).setProgress(100);
			}
		} catch (NoClassDefFoundError ex) {
		}

		for (Player p : teams.get_all_players()) {
			PlayerData pd = playerDataManager.get(p);
			pd.assist_list.clear();
			pd.ldt.clear_damager();
			Inventory inv = p.getInventory();
			for (int i = 0; i < inv.getSize(); i++) {
				if (LSItem.is_underdog_sword(inv.getItem(i))) {
					inv.setItem(i, LSItem.do_underdog_sword(this, teams.get_team(p)));
				}
			}
			if (teams.get_team(p) == winner) {
				pd.addMoney(Litestrike.getInstance().gameConfig.winRoundMoney,
						translatable("crystalized.game.litestrike.money.win_round"));
				SoundEffects.round_won(p);

				// achievement shit
				int killed_percentage = (pd.killsThisRound * 100) / teams.get_enemy_team_of(p).size();
				try {
					Achievement.getAchievement("ls_ace", p).setProgress(killed_percentage);
				} catch (NoClassDefFoundError e) {
				}
			} else {
				pd.addMoney(Litestrike.getInstance().gameConfig.loseRoundMoney,
						translatable("crystalized.game.litestrike.money.loose_round"));
				SoundEffects.round_lost(p);
			}

			// achievement shit, ls_onlyweapon checked and given here
			if (pd.eligibleForOnlyWeaponsAchievement && pd.roundWinsOnlyWeapons != 4
					&& pd.killsThisRound == teams.get_enemy_team_of(p).size()) {
				if (!teams.get_team(p).equals(winner)) {
					continue;
				}
				pd.roundWinsOnlyWeapons++;
				try {
					Achievement a = Achievement.getAchievement("ls_onlyweapons", p);
					a.setProgress((pd.roundWinsOnlyWeapons * 100) / 4); // 100% on 4 round wins
				} catch (NoClassDefFoundError e) {
				}
			}
			pd.killsThisRound = 0;
		}
	}

	// this is called when the last round is over and the podium should begin
	private void start_podium(Team winner) {
		round_state = RoundState.GameFinished;
		phase_timer = 0;
		// the game is over: tell the proxy to remove everyone (including offline players) from rejoin tracking
		String rosterUuids = String.join(",",
				teams.get_all_participant_uuids().stream().map(UUID::toString).toList());
		Litestrike.getInstance().sendPluginMessage("crystalized:main", "end_game", rosterUuids);
		for (Player p : teams.get_participants()) {
			p.getPersistentDataContainer().remove(Teams.TEAM_KEY);
		}
		if (bomb != null) {
			bomb.remove();
			bomb = null;
		}

		for (Player p : teams.get_all_players()) {
			p.setGameMode(GameMode.ADVENTURE);
			p.setAllowFlight(true);
		}

		World w = map.world;

		print_result_table(winner);
		teleport_players_podium(w);
		SoundEffects.round_end_sound(this, winner);

		new BukkitRunnable() {
			@Override
			public void run() {
				LsDatabase.save_game(GameController.this, winner);
				for (Player p : teams.get_all_players()) {
					try {
						LevelManager.giveExperience(p, 5);
						LevelManager.giveMoney(p, 20);
					} catch (NoClassDefFoundError e) {
					}
				}
			}
		}.runTaskAsynchronously(Litestrike.getInstance());

		try {
			for (Player p : teams.get_participants()) {
				InventoryManager.giveLobbyItems(p);
				p.getInventory().setItem(App.BackToHub.slot, App.BackToHub.build());
				p.getInventory().setItem(App.Requeue.slot, App.Requeue.build());
				if (winner.equals(teams.get_team(p))) {
					Achievement.getAchievement("ls_win", p).setProgress(100);
				}
			}
		} catch (NoClassDefFoundError e) {
		}
		// summon fireworks
		new BukkitRunnable() {
			int i = 0;

			@Override
			public void run() {
				i++;
				if (i == 4) {
					cancel();
				}
				for (Player p : teams.get_team_of(winner)) {
					Firework fw = w.spawn(p.getLocation(), Firework.class);
					FireworkMeta fwm = fw.getFireworkMeta();
					fwm.setPower(2);
					FireworkEffect effect1 = FireworkEffect.builder().with(FireworkEffect.Type.BALL).withTrail()
							.withColor(Color.RED).withColor(Color.BLUE).build();
					FireworkEffect effect2 = FireworkEffect.builder().with(FireworkEffect.Type.CREEPER).withFlicker().withTrail()
							.withColor(Color.GREEN).withColor(Color.AQUA).build();
					fwm.addEffects(effect1, effect2);
					fw.setFireworkMeta(fwm);
				}
			}
		}.runTaskTimer(Litestrike.getInstance(), 0, (20 * 2));

		// this sends players back to lobby
		new BukkitRunnable() {
			@Override
			public void run() {
				ByteArrayDataOutput out = ByteStreams.newDataOutput();
				out.writeUTF("Connect");
				out.writeUTF("lobby");
				for (Player p : teams.get_participants()) {
					p.sendPluginMessage(Litestrike.getInstance(), "crystalized:main", out.toByteArray());
				}
			}
		}.runTaskLater(Litestrike.getInstance(), Litestrike.getInstance().gameConfig.finishTime - (20 * 2));
	}

	private void show_announcement(String title_key, String subtitle_key) {
		Component subtitle = subtitle_key == null ? Component.empty()
				: translatable(subtitle_key).color(NamedTextColor.WHITE);
		Audience.audience(teams.get_participants()).showTitle(Title.title(
				translatable(title_key).color(Litestrike.YELLOW).decoration(TextDecoration.BOLD, true),
				subtitle));
	}

	// called when we go from PostRound to PreRound and when the first round starts
	private void next_round() {
		round_state = RoundState.PreRound;
		phase_timer = 0;
		round_start_sound_played = false;
		round_number += 1;

		int switch_round = Litestrike.getInstance().gameConfig.switchRound;
		boolean is_tie_breaker = round_number == (switch_round * 2) + 1;
		boolean is_switching_sides = round_number == switch_round + 1;
		boolean is_last_round_on_side = round_number == switch_round || round_number == switch_round * 2;

		if (is_last_round_on_side && !is_switching_sides && !is_tie_breaker) {
			show_announcement("crystalized.game.litestrike.last_round",
					"crystalized.game.litestrike.spend_money");
		}

		if (bomb != null) {
			bomb.remove();
			bomb = null;
		}

		if (map.map_features != null) {
			// this resets movable parts of the map, like the door on Cargo
			map.map_features.reset_structures();
		}

		if (is_switching_sides && !is_tie_breaker) {
			Audience.audience(teams.get_participants())
					.sendMessage(translatable("crystalized.game.litestrike.switching").color(Litestrike.YELLOW));
			show_announcement("crystalized.game.litestrike.switching", null);
			Bukkit.getLogger().info("Switching the Sides");
			teams.switch_teams();
			//updates the teams presistant datayh contianters when they switch
			teams.updateTeamPDC();
			for (PlayerData pd : playerDataManager.getAll()) {
				pd.removeMoney();
			}
			for (int i = 0; i < round_results.size(); i++) {
				if (round_results.get(i) == Team.Placer) {
					round_results.set(i, Team.Breaker);
				} else {
					round_results.set(i, Team.Placer);
				}
			}
			int tmp = breaker_wins_amt;
			breaker_wins_amt = placer_wins_amt;
			placer_wins_amt = tmp;
			ScoreboardController.setup_scoreboard(this);
			ScoreboardController.set_win_display(this);
			for (Shop s : this.shopList.values()) {
				s.resetEquip();
				s.resetEquipCounters();
			}
		}
		if (is_tie_breaker) {
			Audience.audience(teams.get_participants())
					.sendMessage(translatable("crystalized.game.litestrike.tie_breaker").color(Litestrike.YELLOW));
			show_announcement("crystalized.game.litestrike.tie_breaker_title",
					"crystalized.game.litestrike.tie_breaker");
			for (PlayerData pd : playerDataManager.getAll()) {
				pd.removeMoney();
				pd.addMoney(Litestrike.getInstance().gameConfig.lastRoundMoney,
						translatable("crystalized.game.litestrike.money.last_round"));
			}
			for (Shop s : this.shopList.values()) {
				s.resetEquip();
				s.resetEquipCounters();
			}
		}

		World w = map.world;
		map.raiseBorder(w);

		// teleport everyone to spawn and make them look at enemy spawn
		Location placer_spawn = map.get_placer_spawn(w);
		Location breaker_spawn = map.get_breaker_spawn(w);
		for (Player p : teams.get_breakers()) {
			p.teleport(breaker_spawn);
			p.lookAt(placer_spawn.x(), placer_spawn.y(), placer_spawn.z(), LookAnchor.EYES);
		}
		for (Player p : teams.get_placers()) {
			p.teleport(placer_spawn);
			p.lookAt(breaker_spawn.x(), breaker_spawn.y(), breaker_spawn.z(), LookAnchor.EYES);
		}

		// heal and set everyone to survival
		for (Player p : teams.get_all_players()) {
			Shop.giveDefaultArmor(this, p);
			p.setGameMode(GameMode.SURVIVAL);
			p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
			p.clearActivePotionEffects();

			playerDataManager.get(p).addMoney(Litestrike.getInstance().gameConfig.nextRoundMoney,
					translatable("crystalized.game.litestrike.money.next_round"));
			Shop s = this.getShop(p);
			s.resetEquipCounters();
			s.previousEquip.clear();
			// this is needed because of some weird packet nonsense, to make everyone glow
			p.setSneaking(true);
			p.setSneaking(false);
		}

		// set spectators to spectator_mode every round
		for (Player p : teams.get_spectators()) {
			p.setGameMode(GameMode.SPECTATOR);
		}

		// give bomb to a random player
		// generate int between 0 and placer teams size
		int random = ThreadLocalRandom.current().nextInt(0, teams.get_placers().size());
		Bomb.give_bomb(this, teams.get_placers().get(random));

		Shop.giveShop_and_update(this);
		communicator.giveRadio();
	}

	// this will determine the winner of the round and return it.
	// if the round isnt over, it will return null
	private RoundResult determine_winner() {
		if (bomb instanceof PlacedBomb) {
			PlacedBomb pb = (PlacedBomb) bomb;
			if (pb.is_detonated) {
				return new RoundResult(Team.Placer, RoundEndReason.BOMB_DETONATED);
			}
			if (pb.is_broken) {
				return new RoundResult(Team.Breaker, RoundEndReason.BOMB_DEFUSED);
			}
		}

		boolean all_breakers_dead = true;
		for (Player p : teams.get_breakers()) {
			// if a breaker isnt in spectator mode they are alive
			if (p.getGameMode() != GameMode.SPECTATOR) {
				all_breakers_dead = false;
				break;
			}
		}
		if (all_breakers_dead) {
			return new RoundResult(Team.Placer, RoundEndReason.ALL_BREAKERS_ELIMINATED);
		}

		// if the bomb is Placed we skip the rest of the checks
		if (bomb instanceof PlacedBomb) {
			return null;
		}

		if (phase_timer == Litestrike.getInstance().gameConfig.runningTime) {
			return new RoundResult(Team.Breaker, RoundEndReason.TIME_RAN_OUT);
		}

		// check if all placers are alive
		boolean all_placers_dead = true;
		for (Player p : teams.get_placers()) {
			// if a placer isnt in spectator mode they are alive
			if (p.getGameMode() != GameMode.SPECTATOR) {
				all_placers_dead = false;
				break;
			}
		}
		if (all_placers_dead) {
			return new RoundResult(Team.Breaker, RoundEndReason.ALL_PLACERS_ELIMINATED);
		}

		return null;
	}

	private void print_result_table(Team winner) {
		Audience s = Audience.audience(teams.get_participants());
		s.sendMessage(text("-----------------------------\n").color(NamedTextColor.GOLD));
		s.sendMessage(text(" ʟɪᴛᴇsᴛʀɪᴋᴇ").color(NamedTextColor.GREEN).append(text(" \uE100").color(NamedTextColor.WHITE)));
		s.sendMessage(text("Winner: ").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
				.append(winner == Team.Placer ? Litestrike.PLACER_TEXT : Litestrike.BREAKER_TEXT));
		s.sendMessage(translatable("crystalized.game.generic.gameresults").color(NamedTextColor.BLUE)
				.decorate(TextDecoration.BOLD)
				.append(text(":")));

		List<PlayerData> sorted = playerDataManager.getSortedByScore();
		String[] labels = { " 1st. ", "   2nd. ", "   3rd. " };
		NamedTextColor[] colors = { NamedTextColor.GREEN, NamedTextColor.YELLOW, NamedTextColor.YELLOW };

		for (int i = 0; i < Math.min(3, sorted.size()); i++) {
			PlayerData pd = sorted.get(i);
			Component prefix = i == 0 ? text(" \uE108").color(NamedTextColor.WHITE) : text("");
			s.sendMessage(prefix.append(text(labels[i]).color(colors[i]))
					.append(text(pd.player)).append(text(" ".repeat(20 - pd.player.length())))
					.append(text(pd.kills + " / " + pd.deaths + " / " + pd.assists)));
		}
		s.sendMessage(text("-----------------------------\n").color(NamedTextColor.GOLD));
	}

	// teleports players to the podium
	private void teleport_players_podium(World w) {
		MapData md = this.map;

		if (md.podium == null) {
			// dont teleport if there are no podium coordinates
			return;
		}
		for (Player p : teams.get_all_players()) {
			p.setGameMode(GameMode.ADVENTURE);
		}
		List<PlayerData> sorted = playerDataManager.getSortedByScore();
		Location[] podium = { md.podium.get_first(w), md.podium.get_second(w), md.podium.get_third(w) };
		for (int i = 0; i < sorted.size(); i++) {
			Player p = Bukkit.getPlayer(sorted.get(i).uuid);
			if (p == null) {
				continue;
			}
			p.teleport(i < 3 ? podium[i] : md.podium.get_spawn(w));
		}
	}

	private void check_death_barrier() {
		if (map.map_features == null || map.map_features.death_barrier_y == null) {
			return;
		}
		int barrier = map.map_features.death_barrier_y;

		if (round_state == RoundState.PreRound) {
			for (Player p : teams.get_all_players()) {
				if (p.getWorld() != map.world || p.getGameMode() != GameMode.SURVIVAL
						|| p.getLocation().getY() >= barrier) {
					continue;
				}
				Team team = teams.get_team(p);
				if (team == Team.Placer) {
					p.teleport(map.get_placer_spawn(map.world));
				} else if (team == Team.Breaker) {
					p.teleport(map.get_breaker_spawn(map.world));
				} else {
					continue;
				}
				p.setVelocity(new Vector(0, 0, 0));
				p.setFallDistance(0);
				p.sendMessage(text("You were too low below the map and were teleported back to spawn.").color(Litestrike.YELLOW));
			}
		} else if (round_state == RoundState.Running || round_state == RoundState.PostRound) {
			for (Player p : teams.get_all_players()) {
				if (p.getWorld() != map.world || p.getGameMode() != GameMode.SURVIVAL
						|| p.getLocation().getY() >= barrier) {
					continue;
				}
				Team team = teams.get_team(p);
				if (!Teams.is_playing(team)) {
					continue;
				}
				Audience.audience(teams.get_participants()).sendMessage(
						text(p.getName()).color(Teams.get_team_color(team))
								.append(text(" died because they were too low below the map.").color(Litestrike.YELLOW)));
				p.damage(1000, VOID_DAMAGE_SOURCE);
			}
		}

		if (round_state == RoundState.PreRound || round_state == RoundState.Running) {
			recover_dropped_bomb_below(barrier);
		}
	}

	private void recover_dropped_bomb_below(int barrier) {
		if (!(bomb instanceof DroppedBomb dropped) || dropped.item == null) {
			return;
		}
		if (dropped.item.getLocation().getY() >= barrier) {
			return;
		}
		bomb.remove();
		bomb = null;

		List<Player> placers = teams.get_alive_placers();
		if (placers.isEmpty()) {
			Audience.audience(teams.get_participants())
					.sendMessage(text("The bomb fell too far below the map and was lost.").color(Litestrike.YELLOW));
			return;
		}
		Player recipient = placers.get(ThreadLocalRandom.current().nextInt(placers.size()));
		Bomb.give_bomb(this, recipient);
		Audience.audience(teams.get_participants()).sendMessage(
				text("The bomb fell too far below the map and was given to ").color(Litestrike.YELLOW)
						.append(text(recipient.getName()).color(Teams.PLACER_RED))
						.append(text(".").color(Litestrike.YELLOW)));
	}

	public Shop getShop(OfflinePlayer p) {
		return shopList.get(p.getName());
	}

	public boolean add_spectator(UUID uuid) {
		if (round_state == RoundState.GameFinished) {
			return false;
		}
		return teams.add_command_spectator(uuid);
	}

	public void move_spectator_into_game(Player p) {
		p.getInventory().clear();
		p.getInventory().setItem(App.BackToHub.slot, App.BackToHub.build());
		p.teleport(map.get_queue_spawn(map.world));
		p.setGameMode(GameMode.SPECTATOR);
		ScoreboardController.give_player_scoreboard(p, this);
		bbd.showBossBar();
		teams.updateTeamPDCindividual(p);
		tabList.tick();
	}

	public void handle_spectator_quit(Player p) {
		teams.remove_command_spectator(p.getUniqueId());
	}
}
