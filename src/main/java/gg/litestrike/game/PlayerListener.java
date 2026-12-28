package gg.litestrike.game;

import gg.crystalized.lobby.App;

import gg.crystalized.lobby.Ranks;
import io.papermc.paper.event.entity.EntityLoadCrossbowEvent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import gg.litestrike.game.GameController.RoundState;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.entity.LookAnchor;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.projectiles.ProjectileSource;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;

import java.util.List;

public class PlayerListener implements Listener {

	@EventHandler
	public void onPlayerJump(PlayerJumpEvent e) {
		GameController gc = Litestrike.getInstance().game_of(e.getPlayer());
		if (gc == null) {
			return;
		}
		PlayerData pd = gc.playerDataManager.get(e.getPlayer());
		if (pd != null) {
			pd.jumps += 1;
		}
	}

	@EventHandler
	public void onPLayerQuit(PlayerQuitEvent e) {
		e.quitMessage(text(""));
		e.getPlayer().getPersistentDataContainer().remove(Teams.TEAM_KEY);
		GameController gc = Litestrike.getInstance().game_of(e.getPlayer());
		if (gc == null) {
			return;
		}
		Team player_team = gc.teams.get_team(e.getPlayer());
		if (player_team == Team.Spectator) {
			gc.handle_spectator_quit(e.getPlayer());
			return;
		}
		if (player_team != Team.Placer && player_team != Team.Breaker) {
			return;
		}
		PlayerData pd = gc.playerDataManager.get(e.getPlayer());
		DeathHandler.handleCombatLogout(e.getPlayer());
		pd.did_leave = true;
		pd.ldt.clear_damager();
		pd.assist_list.clear();
	}

	@EventHandler
	public void onArmorStand(PlayerArmorStandManipulateEvent e) {
		e.setCancelled(true);
	}

	@EventHandler
	public void onPlayerJoin(PlayerJoinEvent event) {
		event.joinMessage(text(""));
		Player p = event.getPlayer();
		GameController gc = Litestrike.getInstance().game_of(p);
		MapData md;
		if (gc != null) {
			md = gc.map;
		} else {
			md = Litestrike.getInstance().map_registry.find_free_map();
			if (md == null) {
				p.kick(text("All maps are currently in use, try again later.\n"));
				return;
			}
		}

		p.teleport(md.get_queue_spawn(md.world));
		p.getInventory().clear();
		try {
			// InventoryManager.giveLobbyItems(p); //why - Callum
			Ranks.passiveNames(p, WHITE, null, null);
			p.playerListName(Ranks.getName(p));
			p.getInventory().setItem(App.BackToHub.slot, App.BackToHub.build());
		} catch (NoClassDefFoundError e) {
		}
		p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
		p.setFoodLevel(20);
		p.lookAt(md.get_placer_spawn(md.world), LookAnchor.EYES);
		p.addPotionEffect(new PotionEffect(PotionEffectType.HUNGER, Integer.MAX_VALUE, 1, false, false, true));

		if (gc == null) {
			p.setGameMode(GameMode.SURVIVAL);
			QueueSystem.qsb.show_queue_scoreboard(p);
			//No game is going on so removes any potential teams
			p.getPersistentDataContainer().remove(Teams.TEAM_KEY);
			// hide players currently in games from the queue tab list
			for (Player online : List.copyOf(Bukkit.getOnlinePlayers())) {
				if (online != p && Litestrike.getInstance().game_of(online) != null) {
					p.unlistPlayer(online);
				}
			}

		} else {
			// if we are here, it means the player is rejoining
			gc.teams.add_participant(p);
			PlayerData pd = gc.playerDataManager.get(p);
			if (pd != null) {
				pd.did_leave = false;
			}
			Shop s = gc.getShop(p);

			if (s != null) {
				s.player = p.getName();
			}

			// give player the scoreboard and bossbar again
			ScoreboardController.give_player_scoreboard(p, gc);
			gc.bbd.showBossBar();
			for (Player online : List.copyOf(Bukkit.getOnlinePlayers())) {
				p.unlistPlayer(online);
			}
			//if the player rejoined updates the teams acordingly
			gc.teams.updateTeamPDCindividual(p);

			p.setGameMode(GameMode.SPECTATOR);
			if (gc.round_state == RoundState.PreRound ) {
				World w = gc.map.world;
				Team team = gc.teams.get_team(p);
				Location placer_spawn = gc.map.get_placer_spawn(w);
				Location breaker_spawn = gc.map.get_breaker_spawn(w);
				if (team == Team.Placer) {
					p.teleport(placer_spawn);
					p.lookAt(breaker_spawn.x(), breaker_spawn.y(), breaker_spawn.z(), LookAnchor.EYES);
					p.setGameMode(GameMode.SURVIVAL);
					Shop.giveDefaultArmor(gc, p);
				} else if (team == Team.Breaker) {
					p.teleport(breaker_spawn);
					p.lookAt(placer_spawn.x(), placer_spawn.y(), placer_spawn.z(), LookAnchor.EYES);
					p.setGameMode(GameMode.SURVIVAL);
					Shop.giveDefaultArmor(gc, p);
				}
			}
		}
	}

	@EventHandler
	public void onBlockBreak(BlockBreakEvent event) {
		MapData md = Litestrike.getInstance().map_registry.byWorld(event.getBlock().getWorld());
		if (md != null && md.modify_map_enabled) {
			event.setCancelled(false);
			return;
		}
		event.setCancelled(true);
	}

	@EventHandler
	public void onHangingBreak(HangingBreakByEntityEvent event) {
		MapData md = Litestrike.getInstance().map_registry.byWorld(event.getEntity().getWorld());
		if (md != null && md.modify_map_enabled) {
			event.setCancelled(false);
			return;
		}
		event.setCancelled(true);
	}

	@EventHandler
	public void onInteract(PlayerInteractEvent e) {
		if (e.getClickedBlock() instanceof Hanging) {
			e.setCancelled(true);
			return;
		}

		GameController gc = Litestrike.getInstance().game_of(e.getPlayer());
		if (gc != null && e.getItem() != null && e.getItem().getType() == Material.POTION
				&& gc.round_state == GameController.RoundState.PreRound) {
			e.setCancelled(true);
			return;
		}

		if (gc != null && e.getItem() != null && e.getItem().getType() == Material.POTION) {
			PotionMeta pm = (PotionMeta) e.getItem().getItemMeta();
			e.getPlayer().addPotionEffects(pm.getCustomEffects());
			SoundEffects.potion_drink(e.getPlayer().getLocation());
			if (e.getHand() == EquipmentSlot.HAND) {
				e.getPlayer().getInventory().setItemInMainHand(null);
			} else {
				e.getPlayer().getInventory().setItemInOffHand(null);
			}
		}

		// prevent stripping with axes
		if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getMaterial().name().contains("AXE")) {
			String clicked_name = e.getClickedBlock().getType().name();
			if (clicked_name.contains("LOG") || clicked_name.contains("COPPER")) {
				e.setCancelled(true);
			}
		}

	}

	@EventHandler
	public void onPlayerEntityInteract(PlayerInteractEntityEvent event) {
		if (event.getRightClicked() instanceof Hanging) {
			event.setCancelled(true);
		}
	}

	@EventHandler
	public void onChatEvent(AsyncChatEvent e) {
		GameController gc = Litestrike.getInstance().game_of(e.getPlayer());
		if (gc == null) {
			// waiting players only chat with other waiting players
			e.viewers().removeIf(v -> v instanceof Player viewer
					&& Litestrike.getInstance().game_of(viewer) != null);
			return;
		}

		// game chat stays within this game's participants
		e.viewers().removeIf(v -> v instanceof Player viewer
				&& !gc.teams.is_participant(viewer));
		if (gc.round_state == RoundState.GameFinished) {
			return;
		}

		String msg_text = PlainTextComponentSerializer.plainText().serialize(e.message());
		if (!msg_text.startsWith("@a") && !msg_text.startsWith("@A")) {
			List<Player> enemy_team = gc.teams.get_enemy_team_of(e.getPlayer());
			if (enemy_team == null) {
				// if enemy team is null, it means we got a spectator message, so all teamed
				// players are removed
				e.viewers().removeAll(gc.teams.get_all_players());
			} else {
				e.viewers().removeAll(enemy_team);
			}
		}

		e.renderer(ChatRenderer.viewerUnaware(new LSChatRenderer(gc)));
	}

	@EventHandler
	public void onDamage(EntityDamageEvent e) {
		GameController gc = Litestrike.getInstance().game_in(e.getEntity().getWorld());
		MapData md = Litestrike.getInstance().map_registry.byWorld(e.getEntity().getWorld());
		if (md != null && md.modify_map_enabled) {
			if (e.getEntity() instanceof Player) {
				e.setCancelled(true);
			}
			return;
		}
		if (gc == null || gc.round_state == RoundState.PreRound
				|| gc.round_state == RoundState.GameFinished) {
			e.setCancelled(true);
			return;
		}
		if (e.getEntity() instanceof Player player) {
			PlayerData pd = gc.playerDataManager.get(player);
			if (pd == null) return;
		}

		if (e instanceof EntityDamageByEntityEvent ebe
				&& ebe.getDamager() instanceof Arrow arrow
				&& arrow.getCustomEffects().stream().anyMatch(effect -> effect.getType() == PotionEffectType.REGENERATION)) {
			e.setDamage(0.0);
			return;
		}

		// reduce explosion damage
		if (e.getCause() == DamageCause.ENTITY_EXPLOSION) {
			e.setDamage(e.getDamage() / 3);
		}

		if (e.getEntity() instanceof Hanging) {
			e.setCancelled(true);
			return;
		}

		Entity source = e.getDamageSource().getCausingEntity();
		if (e.getEntity() instanceof ArmorStand) {
			e.setCancelled(true);
			return;
		}

		if (!(source instanceof Player) || !(e.getEntity() instanceof Player)) {
			return;
		}
		Team attacker_team = gc.teams.get_team(source.getUniqueId());
		Team attacked_team = gc.teams.get_team(e.getEntity().getUniqueId());
		if (!Teams.is_playing(attacker_team) || !Teams.is_playing(attacked_team)
				|| attacked_team == attacker_team) {
			e.setCancelled(true);
			return;
		}

		PlayerData pd = gc.playerDataManager.get((Player) source);
		double health = ((Player) e.getEntity()).getHealth();
		double absorption_damage_done = -e.getDamage(EntityDamageEvent.DamageModifier.ABSORPTION);
		if (health - e.getFinalDamage() <= 0) {
			pd.total_damage += health + absorption_damage_done;
		} else {
			pd.total_damage += e.getFinalDamage() + absorption_damage_done;
		}
	}

	@EventHandler
	public void onHunger(FoodLevelChangeEvent event) {
		event.setCancelled(true);
	}

	@EventHandler
	public void onInventoryClick(InventoryClickEvent event) {
		if (event.getSlotType() == InventoryType.SlotType.CRAFTING) {
			event.setCancelled(true);
		}
	}

	@EventHandler
	public void onProjectileHit(ProjectileHitEvent event) {
		//will not run if it didn't hit a block
		//In the future we want we can make so the locator arrow works even if it hit the player by removing this
		if (event.getHitBlock() == null)
			return;

		ProjectileSource shootingEntity = event.getEntity().getShooter();
		if (shootingEntity == null)
			return;

		if (!(event.getEntity() instanceof SpectralArrow locatingArrow)) {
			return;
		}
		// only locating arrows (PDC-marked shop item, see LSItem) run the tracer
		// scan; normal spectral arrows keep vanilla glow behavior
		ItemStack arrowItem = locatingArrow.getItemStack();
		if (arrowItem == null || !arrowItem.hasItemMeta()) {
			return;
		}
		Integer locatingMarker = arrowItem.getItemMeta().getPersistentDataContainer().get(LSItem.LOCATING_ARROW_KEY, PersistentDataType.INTEGER);
		if (!Integer.valueOf(1).equals(locatingMarker)) {
			return;
		}
		if (!(shootingEntity instanceof Player shooter)) {
			return;
		}
		GameController gc = Litestrike.getInstance().game_of(shooter);
		if (gc == null) {
			return;
		}
		Location locatingArrowsLocation = locatingArrow.getLocation().clone();
		if (event.getHitBlockFace() != null) {
			//moves slightly out, so ray traces dont insta hit a block
			locatingArrowsLocation.add(event.getHitBlockFace().getDirection().multiply(0.15));
		}
		Team shooterTeam = gc.teams.get_team(shooter);
		if (shooterTeam == null) {
			return;
		}

		//The repeating task for scaning and locating the enemies
		new BukkitRunnable() {
			//will repeat 3 times
			int repeats = 0;

			@Override
			public void run() {
				if (repeats >= 3 || !locatingArrow.isValid()) {
					locatingArrow.remove();
					cancel();
					return;
				}
				double scanRadius = LSItem.LOCATING_ARROW_RADIUS;
				for (Player enemy : locatingArrowsLocation.getNearbyPlayers(scanRadius)) {
					Team enemysTeam = gc.teams.get_team(enemy);
					if (enemysTeam == null || enemysTeam == shooterTeam) {
						continue;
					}
					Location enemyLocation = enemy.getEyeLocation();
					Vector direction = enemyLocation.toVector().subtract(locatingArrowsLocation.toVector());
					double distance = direction.length();
					if (distance <= 0.0) {
						continue;
					}
					//Does a ray trace, to enssure that the enemy is not behind a wall
					//direction is being normalizied to keep only direction, though it is not nesseray for this method it is safer
					RayTraceResult blocked = locatingArrow.getWorld().rayTraceBlocks(locatingArrowsLocation, direction.normalize(), distance);
					if (blocked != null) {
						continue;
					}
					// warning for the revealed enemy: you have been spotted
					// (player.playSound is heard by this player only, not the world)
					enemy.playSound(enemy.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 0.7F, 1.6F);
					enemy.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 40, 0, false, false, true));

					/*
					* Particle locator logic:
					* Shoots out a particle path from the arrow in the direction of the player, thought of making kinda scan area particles,
					* for perfromanse and practicaly prefered this version a lot better.
					* It guides the players attention towards the enemy rather than distracting with cool scaning effect
					* */

					//This adds a little height so it doesn't point to their feet, but not the head either as it would be annoying for vision
					Location enemyParticleLocation = enemy.getLocation().clone().add(0, 1.0, 0);
					Vector particlesToEnmeyPath = enemyParticleLocation.toVector().subtract(locatingArrowsLocation.toVector());
					double distanseToEnemy = particlesToEnmeyPath.length();
					double particle_spacing = 0.6;

					//This step will be added each time in the loop to particle location as it creates a 0.6 block step in the direction the enemy
					//How it works is it takes the particlesToEnemy path normalizing it keeping direction,meaning it would be lenght 1 ,
					//so that would be 1 block.Then multiplies by spacing to make it 0.6 blocks, to make particles look closer together
					//That is more of a comment for myself cause later I might forget lol.
					Vector step = particlesToEnmeyPath.normalize().multiply(particle_spacing);
					Location particleLocation = locatingArrowsLocation.clone();
					Particle.DustOptions options = new Particle.DustOptions(Color.YELLOW, 1.0F);
					for (double travelled = 0; travelled < distanseToEnemy; travelled += particle_spacing) {
						particleLocation.add(step);
						locatingArrowsLocation.getWorld().spawnParticle(Particle.DUST, particleLocation,
								1,
								0.0,
								0.0,
								0.0,
								0.0,
								options
						);
					}
				}
				repeats++;
			}
		}.runTaskTimer(Litestrike.getInstance(), 0L, 20L);
	}

	// the AOE heal of a healing arrow is the only healing it does, so the
	// vanilla tipped-arrow effect on the directly hit entity is always
	// cancelled
	@EventHandler
	public void onPotionEffect(EntityPotionEffectEvent event) {
		if (event.getCause() != EntityPotionEffectEvent.Cause.ARROW
				|| !(event.getSource() instanceof Arrow arrow)) {
			return;
		}
		boolean healing = arrow.getCustomEffects().stream().anyMatch(effect -> effect.getType() == PotionEffectType.REGENERATION);
		if (healing) {
			event.setCancelled(true);
		}
	}

	// wherever a healing arrow lands - on a block, an enemy or a teammate -
	// it pops a small heal burst: a particle ring marks the area and every
	// teammate of the shooter inside the radius (except the shooter) gets a
	// short regeneration. the arrow deals no damage either way
	@EventHandler
	public void onHealingArrowHit(ProjectileHitEvent event) {
		if (!(event.getEntity() instanceof Arrow arrow)) {
			return;
		}
		boolean healing = arrow.getCustomEffects().stream().anyMatch(effect -> effect.getType() == PotionEffectType.REGENERATION);
		if (!healing) {
			return;
		}
		if (!(arrow.getShooter() instanceof Player shooter)) {
			return;
		}
		GameController gc = Litestrike.getInstance().game_of(shooter);
		if (gc == null) {
			return;
		}
		Team shooter_team = gc.teams.get_team(shooter);
		if (shooter_team == null) {
			return;
		}

		Location impact = arrow.getLocation().clone();
		if (event.getHitBlock() != null && event.getHitBlockFace() != null) {
			// move slightly off the face so the particles are not inside the block
			impact.add(event.getHitBlockFace().getDirection().multiply(0.15));
		}

		// particle indicator: heart burst in the middle, ring on the edge
		impact.getWorld().spawnParticle(Particle.HEART, impact.clone().add(0, 0.4, 0), 5, 0.25, 0.25, 0.25, 0);
		int ring_points = 12;
		for (int i = 0; i < ring_points; i++) {
			double angle = (Math.PI * 2.0 * i) / ring_points;
			Location ring_point = impact.clone().add(
					Math.cos(angle) * LSItem.HEALING_ARROW_RADIUS, 0.1,
					Math.sin(angle) * LSItem.HEALING_ARROW_RADIUS);
			impact.getWorld().spawnParticle(Particle.DUST, ring_point, 1, 0, 0, 0, 0,
					new Particle.DustOptions(Color.LIME, 1.0F));
		}
		impact.getWorld().playSound(impact, Sound.ENTITY_SPLASH_POTION_BREAK, 1.0F, 1.2F);

		// one heal application, 2 seconds of regeneration 2
		for (Player ally : impact.getNearbyPlayers(LSItem.HEALING_ARROW_RADIUS)) {
			if (ally.equals(shooter) || gc.teams.get_team(ally) != shooter_team) {
				continue;
			}
			ally.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 2 * 20, 1, false, false, true));
		}
	}

	@EventHandler
	public void onBowShot(EntityShootBowEvent event) {
		// count one shot per trigger pull (bow or crossbow) during rounds
		GameController gc = Litestrike.getInstance().game_in(event.getEntity().getWorld());
		if (gc == null) {
			return;
		}
		if (gc.round_state != RoundState.PreRound) {
			if (event.getEntity() instanceof Player p) {
				PlayerData pd = gc.playerDataManager.get(p);
				if (pd != null) {
					pd.bow_shots += 1;
				}
			}
			return;
		}
		event.setCancelled(true);
		if (!(event.getEntity() instanceof Player)) {
			return;
		}
		ItemStack weapon = event.getBow();
		if (weapon != null && weapon.getItemMeta() instanceof CrossbowMeta) {
			CrossbowMeta crossbowMeta = (CrossbowMeta) weapon.getItemMeta();
			crossbowMeta.setChargedProjectiles(null);
			weapon.setItemMeta(crossbowMeta);
		}
		if (event.getProjectile() instanceof Arrow) {
			((Player) event.getEntity()).getInventory().addItem(((Arrow) event.getProjectile()).getItemStack());
		} else if (event.getProjectile() instanceof SpectralArrow) {
			((Player) event.getEntity()).getInventory().addItem(((SpectralArrow) event.getProjectile()).getItemStack());
		}

	}

	@EventHandler
	public void loadCrossbow(EntityLoadCrossbowEvent event) {
		GameController gc = Litestrike.getInstance().game_in(event.getEntity().getWorld());
		if (gc != null && gc.round_state == RoundState.PreRound) {
			event.setCancelled(true);
		}
	}
}

class LSChatRenderer implements ChatRenderer.ViewerUnaware {
	private final GameController game;

	public LSChatRenderer(GameController game) {
		this.game = game;
	}

	@Override
	public Component render(Player source, Component sourceDisplayName, Component message) {
		Team t = game.teams.get_team(source);
		TextColor color;
		if (t == null || t == Team.Spectator) {
			color = Teams.SPECTATOR_GREY;
		} else if (t == Team.Breaker) {
			color = TextColor.color(0x22fb30);
		} else {
			color = TextColor.color(0xfb3922);
		}
		return text("<").color(color).append((sourceDisplayName)).append(text("> ")).color(color).append(message)
				.color(color);
	}
}
