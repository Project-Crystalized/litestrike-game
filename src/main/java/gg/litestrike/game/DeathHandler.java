package gg.litestrike.game;

import static org.bukkit.GameMode.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.Component.translatable;
import static net.kyori.adventure.text.format.NamedTextColor.RED;
import static net.kyori.adventure.text.format.TextDecoration.BOLD;
import static org.bukkit.Particle.SOUL_FIRE_FLAME;

public class DeathHandler implements Listener {

	@EventHandler(priority = EventPriority.HIGH)
	public void onPlayerDeath(PlayerDeathEvent e) {
		e.setCancelled(true);
		if (e.getPlayer().getGameMode() != SURVIVAL) {
			return;
		}
		Player p = e.getPlayer();
		GameController gc = Litestrike.getInstance().game_controller();

		if (e.getDamageSource().getDamageType() == DamageType.EXPLOSION) {
			p.getWorld().spawnParticle(SOUL_FIRE_FLAME, p.getLocation().add(0, 1, 0), 80, 1, 1, 1);
		}

		// reset killed player
		p.setGameMode(SPECTATOR);
		p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
		p.getInventory().clear();

		Entity entity = e.getDamageSource().getCausingEntity();
		Player killer = null;
		if (entity != null && entity instanceof Player) {
			killer = (Player) entity;
		}
		if (killer == null) {
			killer = gc.playerDataManager.get(p).ldt.get_last_damager();
			// this might still be null!
		}

		awardKill(p, killer, get_death_icon(e.getDamageSource().getDamageType(), killer));

		gc.getShop(p).resetEquip();
		gc.getShop(p).resetEquipCounters();
	}

	public static void handleCombatLogout(Player p) {
		GameController gc = Litestrike.getInstance().game_controller();
		if (gc == null || gc.round_state != GameController.RoundState.Running) {
			return;
		}
		if (p.getGameMode() == SPECTATOR) {
			return;
		}

		Team victim_team = gc.teams.get_team(p);
		if (victim_team != Team.Placer && victim_team != Team.Breaker) {
			return;
		}

		PlayerData pd = gc.playerDataManager.get(p);
		if (pd == null) {
			return;
		}

		Player killer = pd.ldt.get_last_damager();
		if (killer == null || killer == p || !killer.isOnline()) {
			return;
		}

		Team killer_team = gc.teams.get_team(killer);
		if (killer_team == null || killer_team == victim_team) {
			return;
		}

		awardKill(p, killer, text(" \uE103 "));
		pd.assist_list.clear();
		pd.ldt.clear_damager();
	}

	private static void awardKill(Player p, Player killer, Component icon) {
		GameController gc = Litestrike.getInstance().game_controller();
		send_death_message(p, killer, icon);
		log_death_message(p, killer);

		// give death/kill and money
		gc.playerDataManager.get(p).deaths += 1;
		if (killer != null) {
			gc.playerDataManager.get(killer).kills += 1;
			gc.playerDataManager.get(killer).killsThisRound += 1;
			gc.playerDataManager.get(killer).addMoney(Litestrike.getInstance().gameConfig.killMoney,
					translatable("crystalized.game.litestrike.money.kill")
							.append(text(p.getName()))
							.color(Teams.get_team_color(gc.teams.get_team(killer))));
		}

		List<Player> assisters = get_assisters(p);
		assisters.remove(killer);
		for (Player assister : assisters) {
			gc.playerDataManager.get(assister).assists += 1;
			gc.playerDataManager.get(assister).addMoney(Litestrike.getInstance().gameConfig.assistMoney,
					translatable("crystalized.game.litestrike.money.assist")
							.append(text(p.getName()))
							.color(Teams.get_team_color(gc.teams.get_team(p))));
		}

		Team killed_team = gc.teams.get_team(p);
		if (killed_team == null) {
			Bukkit.getLogger().severe("ERROR did a spectator get killed?!?");
		}
		if (killer != null) {
			int streak = gc.playerDataManager.get(killer).killsThisRound;
			if (streak == 4) {
				Audience.audience(Bukkit.getOnlinePlayers()).sendMessage(
						text(killer.getName()).color(Teams.get_team_color(gc.teams.get_team(killer)))
								.append(text(" is on a ").color(Litestrike.YELLOW))
								.append(text("RAMPAGE").color(RED).decoration(BOLD, true))
								.append(text("! (4 kills this round)").color(Litestrike.YELLOW)));
			} else if (streak >= 5) {
				Audience.audience(Bukkit.getOnlinePlayers()).sendMessage(
						text(killer.getName()).color(Teams.get_team_color(gc.teams.get_team(killer)))
								.append(text(" is ").color(Litestrike.YELLOW))
								.append(text("LEGENDARY").color(TextColor.color(0xb02ae2)).decoration(BOLD, true))
								.append(text("! (" + streak + " kills this round)").color(Litestrike.YELLOW)));
			}
		}
		for (Player player : Bukkit.getOnlinePlayers()) {
			if (player.equals(killer)) {
				SoundEffects.killStreakSound(player, gc.playerDataManager.get(killer).killsThisRound);
			} else if (gc.teams.get_team(player) == killed_team) {
				SoundEffects.ally_death(player);
			} else {
				SoundEffects.enemy_death(player);
			}
		}
	}

	private static List<Player> get_assisters(Player p) {
		GameController gc = Litestrike.getInstance().game_controller();
		List<Player> assiters = new ArrayList<>();
		for (PlayerData pd : gc.playerDataManager.getAll()) {
			if (pd.assist_list.get(p) != null && pd.assist_list.get(p) > 3.9) {
				Player player = Bukkit.getPlayer(pd.uuid);
				if (player != null) {
					assiters.add(player);
				}
			}
		}
		return assiters;
	}

	@EventHandler
	public void onEntityDamage(EntityDamageEvent e) {
		GameController gc = Litestrike.getInstance().game_controller();
		if (gc == null) {
			if (PlayerListener.modify_map_enabled && !(e.getEntity() instanceof Player)) {
				return;
			}
			e.setCancelled(true);
			return;
		}
		if (!(e.getEntity() instanceof Player) || !(e.getDamageSource().getCausingEntity() instanceof Player)) {
			return;
		}
		Player damager = (Player) e.getDamageSource().getCausingEntity();
		Player damage_receiver = (Player) e.getEntity();

		// Bukkit.getLogger().severe("damage dealt: " + e.getFinalDamage());
		// Bukkit.getLogger().severe("raw damage dealt: " + e.getDamage());

		Team damager_team = gc.teams.get_team(damager);
		Team damaged_team = gc.teams.get_team(damage_receiver);
		if (!Teams.is_playing(damager_team) || !Teams.is_playing(damaged_team)
				|| damaged_team == damager_team) {
			e.setCancelled(true);
		} else {
			Map<Player, Double> assist_list = gc.playerDataManager.get(damager).assist_list;
			assist_list.put(damage_receiver, assist_list.getOrDefault(damage_receiver, 0.0) + e.getFinalDamage());

			gc.playerDataManager.get(damage_receiver).ldt.update_damager(damager);
			gc.playerDataManager.get(damager).hits_dealt += 1;
		}
	}

	private Component get_death_icon(DamageType dt, Player killer) {
		if (dt == DamageType.ARROW) {
			if (killer.getInventory().getItemInMainHand().getType() == Material.CROSSBOW
					|| killer.getInventory().getItemInOffHand().getType() == Material.CROSSBOW) {
				return text(" \uE11E "); // CROSSBOW death icon
			}
			return text(" \uE102 "); // BOW death icon
		} else if (dt == DamageType.PLAYER_ATTACK) {
			if (killer.getInventory().getItemInMainHand().getType().toString().toLowerCase().contains("pickaxe")
					|| killer.getInventory().getItemInOffHand().getType().toString().toLowerCase().contains("pickaxe")) {
				return text(" \uE11E "); // CROSSBOW death icon
			}
			if (killer.getInventory().getItemInMainHand().getType().toString().toLowerCase().contains("axe")
					|| killer.getInventory().getItemInOffHand().getType().toString().toLowerCase().contains("axe")) {
				return text(" \uE11F "); // PICKAXE death icon
			}
			return text(" \uE101 "); // SWORD death icon
		} else {
			return text(" \uE103 "); // generic death icon
		}
	}

	private static void log_death_message(Player p, Player killer) {
		GameController gc = Litestrike.getInstance().game_controller();
		String log_msg = p.getName() + "(" + gc.teams.get_team(p) + ") was killed by ";
		if (killer != null) {
			log_msg = log_msg + killer.getName() + "(" + gc.teams.get_team(killer) + ")";
		}
		Bukkit.getLogger().info(log_msg);
	}

	private static final Component death_prefix = text("[\uE103]");

	private static void send_death_message(Player p, Player killer, Component icon) {
		GameController gc = Litestrike.getInstance().game_controller();
		Component player_name = text(p.getName()).color(Teams.get_team_color(gc.teams.get_team(p)));
		Component death_message = text("  ");

		if (killer != null) {
			Component killer_name = text(killer.getName()).color(Teams.get_team_color(gc.teams.get_team(killer)));
			death_message = death_message.append(killer_name);
		}

		death_message = death_message.append(icon).append(player_name);

		Audience.audience(Bukkit.getOnlinePlayers()).sendMessage(death_prefix.append(death_message));
	}
}
