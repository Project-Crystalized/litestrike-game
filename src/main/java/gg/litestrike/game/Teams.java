package gg.litestrike.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.persistence.PersistentDataType;

public class Teams {
	private final Map<UUID, Team> roles = new ConcurrentHashMap<>();
	// spectators added by admin command are detached when they leave the server
	private final Set<UUID> command_spectators = ConcurrentHashMap.newKeySet();

	public static final TextColor PLACER_RED = TextColor.color(0xe31724);
	public static final TextColor BREAKER_GREEN = TextColor.color(0x0f9415);
	public static final TextColor SPECTATOR_GREY = TextColor.color(0xb0a2a2);
	// The team pdc for the cry_essentials plugin to tell which team is on which side
	public static final NamespacedKey TEAM_KEY = new NamespacedKey("crystalized", "team");

	// there are basically 3 ways to generate partys:
	// skillbased: generate_fair_teams
	// random: generate_random_teams
	// manual: both skillbased and random will take partys into account
	public Teams(Collection<Player> roster, boolean ranked) {
		GameConfig game_conf = Litestrike.getInstance().gameConfig;
		Audience roster_audience = Audience.audience(roster);
		if (game_conf.manualTeamsEnabled) {
			create_manual_teams(game_conf, roster);
			if (uuidsWithRole(Team.Breaker).isEmpty() || uuidsWithRole(Team.Placer).isEmpty()) {
				Bukkit.getLogger().severe("One of the two teams was empty, pls check the manual team selection!");
			}
			add_spectators(roster);
			log_teams("manual", namesWithRole(Team.Breaker), namesWithRole(Team.Placer), null, roster_audience);
			return;
		}

		List<String> pool = new ArrayList<>();
		for (Player p : roster) {
			pool.add(p.getName());
		}

		List<String> list;
		if (ranked) {
			list = generate_fair_teams(pool, roster_audience);
		} else {
			list = generate_random_teams(pool);
		}
		int middle = list.size() / 2;

		// if odd, breakers get more
		for (int i = 0; i < list.size(); i++) {
			Player p = Bukkit.getPlayerExact(list.get(i));
			if (p == null) {
				continue;
			}
			roles.put(p.getUniqueId(), i < middle ? Team.Breaker : Team.Placer);
		}
		add_spectators(roster);

		if (!ranked) {
			log_teams("random", list.subList(0, middle), list.subList(middle, list.size()), null, roster_audience);
		}
	}

	private void add_spectators(Collection<Player> roster) {
		for (Player p : roster) {
			roles.putIfAbsent(p.getUniqueId(), Team.Spectator);
		}
	}

	private void create_manual_teams(GameConfig gc, Collection<Player> roster) {
		Bukkit.getLogger().info("creating teams from manual selection");
		Map<String, Player> by_name = new HashMap<>();
		for (Player p : roster) {
			by_name.put(p.getName(), p);
		}

		for (String name : gc.breakers) {
			Player p = by_name.get(name);
			if (p != null) {
				roles.put(p.getUniqueId(), Team.Breaker);
			}
		}
		for (String name : gc.placers) {
			Player p = by_name.get(name);
			if (p != null) {
				roles.put(p.getUniqueId(), Team.Placer);
			}
		}
	}

	private List<String> generate_random_teams(List<String> pool) {
		return Litestrike.getInstance().party_manager.generate_teams(pool);
	}

	private List<String> generate_fair_teams(List<String> pool, Audience roster_audience) {
		List<String> best_team = Litestrike.getInstance().party_manager.generate_teams(pool);
		List<PlayerRankedData> player_ranks = PlayerRankedData.load_player_data(null);

		int best_diff_score = get_diff_score(best_team, player_ranks);
		for (int i = 0; i < 3; i++) {
			List<String> new_team = Litestrike.getInstance().party_manager.generate_teams(pool);
			int new_diff_score = get_diff_score(new_team, player_ranks);

			if (new_diff_score < best_diff_score) {
				best_team = new_team;
				best_diff_score = new_diff_score;
			}
		}

		// same split as in Teams(): if odd, breakers get more
		int middle = best_team.size() / 2;
		log_teams("fair (ranked)", best_team.subList(0, middle), best_team.subList(middle, best_team.size()), player_ranks, roster_audience);
		return best_team;
	}

	private int get_diff_score(List<String> teams, List<PlayerRankedData> player_ranks) {
		int middle = teams.size() / 2;

		List<String> tmp_breakers = teams.subList(0, middle);
		List<String> tmp_placers = teams.subList(middle, teams.size());
		int breaker_score = Ranking.get_total_rp_team(tmp_breakers, player_ranks);
		int placer_score = Ranking.get_total_rp_team(tmp_placers, player_ranks);

		return Math.abs(breaker_score - placer_score);
	}

	public void switch_teams() {
		roles.replaceAll((uuid, team) -> {
			if (team == Team.Breaker) {
				return Team.Placer;
			} else if (team == Team.Placer) {
				return Team.Breaker;
			}
			return team;
		});
	}

	private void log_teams(String variant, List<String> breakers, List<String> placers, List<PlayerRankedData> ranks,
			Audience roster_audience) {
		Bukkit.getLogger().info("[Teams] variant: " + variant);
		String breaker_line = log_team("breakers", breakers, ranks);
		String placer_line = log_team("placers", placers, ranks);
		if (ranks != null) {
			// ranked team-making is public: mirror the console breakdown into chat
			roster_audience.sendMessage(Component.text(breaker_line).color(BREAKER_GREEN));
			roster_audience.sendMessage(Component.text(placer_line).color(PLACER_RED));
		}
	}

	private String log_team(String team_name, List<String> team, List<PlayerRankedData> ranks) {
		HashMap<String, Integer> rp = new HashMap<>();
		if (ranks != null) {
			for (PlayerRankedData prd : ranks) {
				String name = Bukkit.getOfflinePlayer(prd.uuid).getName();
				if (name != null) {
					rp.put(name, prd.rp);
				}
			}
		}
		long total = 0;
		int counted = 0;
		ArrayList<String> parts = new ArrayList<>();
		for (String name : team) {
			int party_size = Litestrike.getInstance().party_manager.get_party_of(name).size();
			String party = party_size == 0 ? "solo" : "party of " + party_size;
			Integer r = rp.get(name);
			if (r == null) {
				parts.add(name + " [unranked, " + party + "]");
			} else {
				total += r;
				counted++;
				parts.add(name + " [" + r + " rp, " + party + "]");
			}
		}
		String avg = counted > 0 ? "" + (total / counted) : "n/a";
		String line = "[Teams] " + team_name + " (" + team.size() + " players, avg " + avg + " rp): " + String.join(", ", parts);
		Bukkit.getLogger().info(line);
		return line;
	}

	public List<Player> get_placers() {
		return get_players(Team.Placer, false);
	}

	public List<Player> get_alive_placers() {
		return get_players(Team.Placer, true);
	}

	public List<Player> get_breakers() {
		return get_players(Team.Breaker, false);
	}

	public List<Player> get_alive_breakers() {
		return get_players(Team.Breaker, true);
	}

	public List<Player> get_spectators() {
		return get_players(Team.Spectator, false);
	}

	private List<Player> get_players(Team role, boolean alive) {
		List<Player> player_list = new ArrayList<>();
		for (Player p : get_participants()) {
			if (roles.get(p.getUniqueId()) != role) {
				continue;
			}
			if (!alive || !p.getGameMode().equals(GameMode.SPECTATOR)) {
				player_list.add(p);
			}
		}
		return player_list;
	}

	public List<Player> get_participants() {
		List<Player> player_list = new ArrayList<>();
		for (UUID uuid : roles.keySet()) {
			Player p = Bukkit.getPlayer(uuid);
			if (p != null && p.isConnected()) {
				player_list.add(p);
			}
		}
		return player_list;
	}

	public boolean is_participant(Player p) {
		return roles.containsKey(p.getUniqueId());
	}

	// All roster UUIDs for this game, including players who are currently offline.
	public Set<UUID> get_all_participant_uuids() {
		return new HashSet<>(roles.keySet());
	}

	public void add_participant(Player p) {
		roles.putIfAbsent(p.getUniqueId(), Team.Spectator);
	}

	public boolean add_command_spectator(UUID uuid) {
		if (roles.putIfAbsent(uuid, Team.Spectator) != null) {
			return false;
		}
		command_spectators.add(uuid);
		return true;
	}

	public void remove_command_spectator(UUID uuid) {
		if (command_spectators.remove(uuid)) {
			roles.remove(uuid, Team.Spectator);
		}
	}

	public List<Player> get_enemy_team_of(Player p) {
		Team team = get_team(p);
		if (team == Team.Breaker) {
			return get_placers();
		} else if (team == Team.Placer) {
			return get_breakers();
		} else {
			return null;
		}
	}

	public List<Player> get_team_of(Team t) {
		if (t == null || t == Team.Spectator) {
			return List.of();
		}
		return get_players(t, false);
	}

	public List<UUID> get_initial_placers() {
		return uuidsWithRole(Team.Placer);
	}

	public List<UUID> get_initial_breakers() {
		return uuidsWithRole(Team.Breaker);
	}

	private List<UUID> uuidsWithRole(Team role) {
		List<UUID> uuids = new ArrayList<>();
		for (Map.Entry<UUID, Team> entry : roles.entrySet()) {
			if (entry.getValue() == role) {
				uuids.add(entry.getKey());
			}
		}
		return uuids;
	}

	private List<String> namesWithRole(Team role) {
		List<String> names = new ArrayList<>();
		for (UUID uuid : uuidsWithRole(role)) {
			Player p = Bukkit.getPlayer(uuid);
			if (p != null) {
				names.add(p.getName());
			}
		}
		return names;
	}

	public List<Player> get_all_players() {
		List<Player> new_list = new ArrayList<>();
		new_list.addAll(this.get_breakers());
		new_list.addAll(this.get_placers());
		return new_list;
	}

	public static boolean is_playing(Team t) {
		return t == Team.Placer || t == Team.Breaker;
	}

	public boolean is_playing(Player p) {
		return is_playing(get_team(p));
	}

	public Team get_team(Player p) {
		return roles.get(p.getUniqueId());
	}

	public Team get_team(UUID uuid) {
		return roles.get(uuid);
	}

	public static TextColor get_team_color(Team t) {
		if (t == Team.Breaker) {
			return BREAKER_GREEN;
		} else if (t == Team.Placer) {
			return PLACER_RED;
		} else {
			return SPECTATOR_GREY;
		}
	}
	// This puts the players team in to PDC so esentials can tell which players are on which team
	// The names of teams can be different in each game, the essentials only need to compare if the name are called the same

	public void updateTeamPDC() {
		for (Player player : get_participants()) {
			updateTeamPDCindividual(player);
		}
	}

	public void updateTeamPDCindividual(Player player) {
		Team team = get_team(player);
		if (team == Team.Breaker) {
			player.getPersistentDataContainer().set(TEAM_KEY, PersistentDataType.STRING, "breaker");
		} else if (team == Team.Placer) {
			player.getPersistentDataContainer().set(TEAM_KEY, PersistentDataType.STRING, "placer");
		} else {
			// If it is null makes sure that the key is removed, specators team must be null
			// for proper arrow particles
			player.getPersistentDataContainer().remove(TEAM_KEY);
		}
	}
}
