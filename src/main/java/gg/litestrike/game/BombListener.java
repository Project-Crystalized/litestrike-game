package gg.litestrike.game;

import gg.crystalized.lobby.Achievement;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.Component.translatable;
import static net.kyori.adventure.text.format.TextDecoration.BOLD;
import gg.litestrike.game.GameController.RoundState;
import gg.litestrike.game.mapfeatures.MapFeatures;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import static org.bukkit.Particle.*;

public class BombListener implements Listener {

	int is_planting = 0;

	int planting_counter = 0;
	int breaking_counter = 0;

	Block last_planting_block;

	BlockFace planting_face;

	List<MiningPlayer> mining_players = new ArrayList<>();

	BombModel bomb_model = new BombModel();

	Player last_planting_player;

	private final GameController game;

	public BombListener(GameController game) {
		this.game = game;
	}

	public void tick() {
		GameController gc = game;

		if (is_planting > 0) {
					planting_counter += 1;
					bomb_model.raise_bomb(planting_counter, planting_face);
				if (planting_counter == Litestrike.getInstance().gameConfig.plantTime) {
					if (!(gc.bomb instanceof InvItemBomb)) {
						// the planting state was orphaned (carrier died, dropped the bomb or the round ended)
						cancel_planting();
					} else {
						InvItemBomb iib = (InvItemBomb) gc.bomb;
						iib.place_bomb(last_planting_block.getRelative(planting_face), bomb_model, planting_face);
						last_planting_block.getWorld()
								.spawnParticle(REVERSE_PORTAL, last_planting_block.getLocation().add(0.5, 0.5, 0.5), 5000);
						reset();
						gc.playerDataManager.get(last_planting_player).plants += 1;
						gc.playerDataManager.get(last_planting_player)
								.addMoney(Litestrike.getInstance().gameConfig.plantMoney,
										translatable("crystalized.game.litestrike.money.plant"));
					}

				}
				} else {
					if (planting_counter > 1) {
						Block bomb_block = last_planting_block.getRelative(planting_face);
						SoundEffects.stop_planting(Audience.audience(game.teams.get_participants()), bomb_block.getX(), bomb_block.getY(), bomb_block.getZ());
						bomb_model.remove();
					}
					planting_counter = 0;
				}

				// always decrease timer
				is_planting -= 1;

				////// BReaking from here

				for (MiningPlayer mp : mining_players) {
					mp.timer -= 1;
				}
				if (mining_players.removeIf(mp -> mp.timer == 0)) {
					bomb_model.stop_bomb_mining();
				}

				if (mining_players.size() > 0) {
					if (is_anyone_mining_with_iron_pick()) {
						breaking_counter += 1;
					}
					breaking_counter += 1;
					PlacedBomb b = (PlacedBomb) gc.bomb;
					if ((breaking_counter < 60 && breaking_counter % 2 == 0) || breaking_counter > 60) {
						mining_players.get(0).p.getWorld()
								.spawnParticle(CRIMSON_SPORE, b.block.getLocation().add(0.5, 0.5, 0.5), breaking_counter / 20, 0, 0, 0);
					}
					if (breaking_counter >= Litestrike.getInstance().gameConfig.breakTime) {
						for (Player p : gc.teams.get_participants()) {
							p.playSound(b.block.getLocation(), "crystalized:effect.shard.deactivation", 4, 1);
						}

						b.is_broken = true;
						b.remove();
						// mining_players.get(0).p.getWorld()
						// .spawnParticle(CHERRY_LEAVES, b.block.getLocation().add(0.5, 0.5, 0.5), 5000,
						// 1, 1, 1);
						Component broken_by_text = text("ᴛʜᴇ ʙᴏᴍʙ ʜᴀꜱ ʙᴇᴇɴ ʙʀᴏᴋᴇɴ ʙʏ: ").color(Litestrike.YELLOW);
						int i = 0;
						for (MiningPlayer mp : mining_players) {
							if (i == 0) {
								broken_by_text = broken_by_text.append(text(mp.p.getName()).color(Teams.BREAKER_GREEN));
							} else {
								broken_by_text = broken_by_text.append(text(" & " + mp.p.getName()).color(Teams.BREAKER_GREEN));
							}
							i++;
						}
						broken_by_text = broken_by_text.append(text("!").color(Litestrike.YELLOW));
						Audience.audience(gc.teams.get_participants())
								.sendMessage(broken_by_text);

						// achievement shit, ls_quickdefuser achievement
						if (gc.phase_timer >= 20 &&
								gc.teams.get_alive_placers()
										.size() == gc.teams.get_placers().size()) {
							for (MiningPlayer mp : mining_players) {
								try {
									Achievement.getAchievement("ls_quickdefuser", mp.p).setProgress(100);
								} catch (NoClassDefFoundError e) {
								}
							}
						}

						gc.playerDataManager.get(mining_players.get(0).p).breaks += 1;
						gc.playerDataManager.get(mining_players.get(0).p)
								.addMoney(Litestrike.getInstance().gameConfig.breakMoney,
										translatable("crystalized.game.litestrike.money.break"));
						reset();
					}
				} else {
					breaking_counter = 0;
				}
	}

	public void onPLayerQuit(PlayerQuitEvent e) {
		GameController gc = game;
		if (gc == null) {
			return;
		}
		remove_mining_player(e.getPlayer());
		if (!(gc.bomb instanceof InvItemBomb)) {
			return;
		}
		InvItemBomb b = (InvItemBomb) gc.bomb;
		if (e.getPlayer() == b.player) {
			cancel_planting();
			Item i = e.getPlayer().getWorld().dropItem(e.getPlayer().getLocation(), Bomb.bomb_item());
			b.drop_bomb(i);
		}
	}

	public void onBlockDamage(BlockDamageEvent e) {
		GameController gc = game;
		Material held_item = e.getPlayer().getInventory().getItemInMainHand().getType();
		if (gc == null ||
				gc.teams.get_team(e.getPlayer()) != Team.Breaker ||
				!(gc.bomb instanceof PlacedBomb) ||
				!(held_item == Material.STONE_PICKAXE || held_item == Material.IRON_PICKAXE) ||
				e.getPlayer().getGameMode() != GameMode.SURVIVAL) {
			return;
		}

		if (is_player_mining(e.getPlayer())) {
			return;
		}

		// if not mining the bomb, return
		PlacedBomb pb = (PlacedBomb) gc.bomb;
		if (!pb.block.equals(e.getBlock())) {
			return;
		}

		mining_players.add(new MiningPlayer(e.getPlayer()));
		bomb_model.bomb_mining();
		SoundEffects.start_breaking(Audience.audience(game.teams.get_participants()), pb.block.getX(), pb.block.getY(), pb.block.getZ());
	}

	public void onDamageAbort(BlockDamageAbortEvent e) {
		remove_mining_player(e.getPlayer());
	}

	public void onSwingArm(PlayerArmSwingEvent e) {
		GameController gc = game;
		Material held_item = e.getPlayer().getInventory().getItemInMainHand().getType();
		if (gc == null ||
				gc.teams.get_team(e.getPlayer()) != Team.Breaker ||
				!(gc.bomb instanceof PlacedBomb) ||
				!(held_item == Material.STONE_PICKAXE || held_item == Material.IRON_PICKAXE) ||
				e.getPlayer().getGameMode() != GameMode.SURVIVAL) {
			remove_mining_player(e.getPlayer());
			return;
		}
		for (MiningPlayer mp : mining_players) {
			if (mp.p == e.getPlayer()) {
				mp.timer = 7 + ping_compensation_ticks(e.getPlayer());
				e.getPlayer().sendActionBar(text(renderBreakingProgress()));
				return;
			}
		}

		// check if add players to mining_players
		PlacedBomb pb = (PlacedBomb) gc.bomb;
		Block target = e.getPlayer().getTargetBlockExact(5, FluidCollisionMode.NEVER);
		if (target == null) {
			return;
		}
		if (target.equals(pb.block)) {
			mining_players.add(new MiningPlayer(e.getPlayer()));
			bomb_model.bomb_mining();
			SoundEffects.start_breaking(Audience.audience(game.teams.get_participants()), pb.block.getX(), pb.block.getY(), pb.block.getZ());
		} else {
			remove_mining_player(e.getPlayer());
		}
	}

	public void announce_detonated_while_mining() {
		if (mining_players.isEmpty()) {
			return;
		}
		int break_time = Litestrike.getInstance().gameConfig.breakTime;
		int remaining_ticks = break_time - breaking_counter;
		if (remaining_ticks > 20 * 4) {
			return;
		}
		String secs = String.format("%.2fs", remaining_ticks / 20.0);
		Component msg = text("ᴛʜᴇ ʙᴏᴍʙ ᴇxᴘʟᴏᴅᴇᴅ ")
				.color(Litestrike.YELLOW)
				.append(text(secs).color(NamedTextColor.RED).decorate(BOLD))
				.append(text(" ꜱᴇᴄᴏɴᴅꜱ ʙᴇꜰᴏʀᴇ ").color(Litestrike.YELLOW));
		for (int i = 0; i < mining_players.size(); i++) {
			if (i > 0) {
				msg = msg.append(text(" & ").color(Litestrike.YELLOW));
			}
			msg = msg.append(text(mining_players.get(i).p.getName()).color(Teams.BREAKER_GREEN));
		}
		msg = msg.append(text(" ᴡᴏᴜʟᴅ ʜᴀᴠᴇ ʙʀᴏᴋᴇɴ ɪᴛ!").color(Litestrike.YELLOW));
		Audience.audience(game.teams.get_participants()).sendMessage(msg);
	}

	private void remove_mining_player(Player p) {
		if (mining_players.removeIf(mp -> mp.p == p)) {
			if (mining_players.size() == 0) {
				bomb_model.stop_bomb_mining();
			}
		}
	}

	private boolean is_player_mining(Player p) {
		return mining_players.stream().anyMatch(mp -> mp.p == p);
	}

	private boolean is_anyone_mining_with_iron_pick() {
		return mining_players.stream().anyMatch(mp -> mp.p.getInventory().getItemInMainHand().getType() == Material.IRON_PICKAXE);
	}

	public void onInteractPlacing(PlayerInteractEvent e) {
		GameController gc = game;
		if (!gc.map.modify_map_enabled
				&& e.getClickedBlock() != null && isInteractable(e.getClickedBlock().getType())) {
			e.setCancelled(true);
		}
		ItemStack held_item_main = e.getPlayer().getInventory().getItemInMainHand();
		ItemStack held_item_off = e.getPlayer().getInventory().getItemInOffHand();

		boolean is_holding_bomb = held_item_main.equals(Bomb.bomb_item()) || held_item_off.equals(Bomb.bomb_item());

		if (e.getAction() == Action.RIGHT_CLICK_BLOCK && is_holding_bomb) {
			e.setCancelled(true);
		}

		if (gc == null ||
				gc.round_state != RoundState.Running ||
				e.getItem() == null ||
				!is_holding_bomb ||
				e.getAction() != Action.RIGHT_CLICK_BLOCK ||
				!e.getClickedBlock().getRelative(e.getBlockFace()).isReplaceable() ||
				e.getClickedBlock().getType() != gc.map.bomb_plant_block ||
				!(gc.bomb instanceof InvItemBomb)) {
			return;
		}

		MapFeatures mf = gc.map.map_features;
		if (mf != null) {
			if (!mf.can_plant_below && e.getBlockFace() == BlockFace.DOWN) {
				return;
			}
			if (!mf.can_plant_side && !(e.getBlockFace() == BlockFace.DOWN || e.getBlockFace() == BlockFace.UP)) {
				return;
			}
		}

		// sanity check
		if (gc.teams.get_team(e.getPlayer()) != Team.Placer) {
			Bukkit.getLogger().severe("ERROR: A Not Placer planted the bomb!");
		}

		if (is_planting < 0) {
			last_planting_block = e.getClickedBlock();
			SoundEffects.start_planting(Audience.audience(game.teams.get_participants()), last_planting_block.getX(), last_planting_block.getY(), last_planting_block.getZ());
			bomb_model.spawn_model(last_planting_block.getLocation());
		}
		is_planting = 6 + ping_compensation_ticks(e.getPlayer());

		e.getPlayer().sendActionBar(text(renderPlacingProgress()));
		last_planting_player = e.getPlayer();

		// if player starts looking at a different block, reset planting progress
		// FIXME last_planting_block is null on the first planting tick, so the first
		// tick is wasted
		if (!e.getClickedBlock().equals(last_planting_block)) {
			is_planting = 0;
		}
		planting_face = e.getBlockFace();
	}
	//checks if player is using the bomb to prevent the action bar from being overwriten by anti heal and supporting arrow heal cool down
	public boolean isUsingBomb(Player player) {
		//checks if the planeter is planting
		if (player == last_planting_player && is_planting > 0) {
			return true;
		}
		//checks if mining
		return is_player_mining(player);
	}

	public void onDrop(PlayerDropItemEvent e) {
		GameController gc = game;
		if (gc == null) {
			e.setCancelled(true);
			return;
		}
		if (!e.getItemDrop().getItemStack().equals(Bomb.bomb_item())) {
			String item_name = e.getItemDrop().getItemStack().getType().toString().toLowerCase();
			// Changed so that people can share arrows, potions and apples during the round.
			// - Mish
			// Because why shouldn't they
			if (item_name.contains("arrow")
					|| e.getItemDrop().getItemStack().getType() == Material.POTION
					|| e.getItemDrop().getItemStack().getType() == Material.GOLDEN_APPLE) {
				return;
			} else {
				// Prevent's anything else from being droped
				e.setCancelled(true);
				// Prevents the bomb code from excecuting if it is not a bomb
				return;
			}
		}
		reset();
		cancel_planting();
		InvItemBomb ib = (InvItemBomb) gc.bomb;
		ib.drop_bomb(e.getItemDrop());
	}

	public void onDeath(PlayerDeathEvent e) {
		GameController gc = game;
		if (gc == null) {
			return;
		}
		remove_mining_player(e.getPlayer());
		Bomb b = gc.bomb;
		if (b == null) {
			Bukkit.getLogger().severe("a player died while no bomb existed? is that possible?");
			return;
		}
		if (b instanceof InvItemBomb && ((InvItemBomb) b).player == e.getPlayer()) {
			cancel_planting();
			Item i = e.getPlayer().getWorld().dropItem(e.getPlayer().getLocation(), Bomb.bomb_item());
			((InvItemBomb) b).drop_bomb(i);
		}
	}

	public void onPickup(EntityPickupItemEvent e) {
		GameController gc = game;
		if (gc == null) {
			e.setCancelled(true);
			return;
		}
		if (!e.getItem().getItemStack().equals(Bomb.bomb_item())) {
			return;
		}
		e.setCancelled(true);
		if (e.getEntity() instanceof Player player
				&& gc.teams.get_team(player) == Team.Placer) {
			// if it got picked up by a player and that player is placer, then proceed
			Bomb.give_bomb(gc, player);
		}
	}

	// renders the breakingprogres for the action bar
	private String renderBreakingProgress() {
		return renderProgress(breaking_counter, Litestrike.getInstance().gameConfig.breakTime);
	}

	private String renderPlacingProgress() {
		return renderProgress(planting_counter, Litestrike.getInstance().gameConfig.plantTime);
	}

	private String renderProgress(int counter, int time) {
		int done = Math.min(counter * 10 / time, 10);
		StringBuilder bar = new StringBuilder("[");
		bar.append("=".repeat(done));
		if (done < 10) {
			bar.append(">");
			bar.append(" ".repeat(9 - done));
		}
		return bar.append("]").toString();
	}

	private void reset() {
		is_planting = 0;
		planting_counter = 0;
		breaking_counter = 0;
		mining_players.clear();
		last_planting_block = null;
	}

	private void cancel_planting() {
		bomb_model.remove();
		is_planting = 0;
		planting_counter = 0;
		last_planting_block = null;
		last_planting_player = null;
	}

	public void cleanup() {
		cancel_planting();
		reset();
	}

	private int ping_compensation_ticks(Player p) {
		return Math.min(p.getPing() / 50, 10);
	}

	private static final Set<Material> NON_INTERACTABLE = Set.of(
			Material.PUMPKIN, Material.REDSTONE_ORE, Material.REDSTONE_WIRE);

	public static boolean isInteractable(Material type) {
		if (!type.isInteractable()) {
			return false;
		}
		if (type == Material.IRON_TRAPDOOR) {
			return false;
		}
		String name = type.name();
		return !name.endsWith("_STAIRS") && !name.endsWith("_FENCE")
				&& !NON_INTERACTABLE.contains(type);
	}
}

class MiningPlayer {
	Player p;
	int timer = 12;

	public MiningPlayer(Player p) {
		this.p = p;
	}
}

class BombEventListener implements Listener {
	@EventHandler
	public void onPLayerQuit(PlayerQuitEvent e) {
		GameController game = Litestrike.getInstance().game_of(e.getPlayer());
		if (game != null) {
			game.bombListener.onPLayerQuit(e);
		}
	}

	@EventHandler
	public void onBlockDamage(BlockDamageEvent e) {
		GameController game = Litestrike.getInstance().game_of(e.getPlayer());
		if (game != null) {
			game.bombListener.onBlockDamage(e);
		}
	}

	@EventHandler
	public void onDamageAbort(BlockDamageAbortEvent e) {
		GameController game = Litestrike.getInstance().game_of(e.getPlayer());
		if (game != null) {
			game.bombListener.onDamageAbort(e);
		}
	}

	@EventHandler
	public void onSwingArm(PlayerArmSwingEvent e) {
		GameController game = Litestrike.getInstance().game_of(e.getPlayer());
		if (game != null) {
			game.bombListener.onSwingArm(e);
		}
	}

	@EventHandler(priority = EventPriority.LOW)
	public void onInteract(PlayerInteractEvent e) {
		GameController game = Litestrike.getInstance().game_of(e.getPlayer());
		if (game != null) {
			game.bombListener.onInteractPlacing(e);
			return;
		}

		MapData md = Litestrike.getInstance().map_registry.byWorld(e.getPlayer().getWorld());
		if ((md == null || !md.modify_map_enabled)
				&& e.getClickedBlock() != null && BombListener.isInteractable(e.getClickedBlock().getType())) {
			e.setCancelled(true);
		}

		ItemStack held_item_main = e.getPlayer().getInventory().getItemInMainHand();
		ItemStack held_item_off = e.getPlayer().getInventory().getItemInOffHand();
		boolean is_holding_bomb = held_item_main.equals(Bomb.bomb_item()) || held_item_off.equals(Bomb.bomb_item());
		if (e.getAction() == Action.RIGHT_CLICK_BLOCK && is_holding_bomb) {
			e.setCancelled(true);
		}
	}

	@EventHandler
	public void onInvPickup(InventoryPickupItemEvent e) {
		if (e.getItem().getItemStack().equals(Bomb.bomb_item())) {
			e.setCancelled(true);
		}
	}

	@EventHandler
	public void onDrop(PlayerDropItemEvent e) {
		GameController game = Litestrike.getInstance().game_of(e.getPlayer());
		if (game != null) {
			game.bombListener.onDrop(e);
			return;
		}
		e.setCancelled(true);
	}

	@EventHandler
	public void onDeath(PlayerDeathEvent e) {
		GameController game = Litestrike.getInstance().game_of(e.getPlayer());
		if (game != null) {
			game.bombListener.onDeath(e);
		}
	}

	@EventHandler
	public void onPickup(EntityPickupItemEvent e) {
		GameController game = Litestrike.getInstance().game_in(e.getEntity().getWorld());
		if (game != null) {
			game.bombListener.onPickup(e);
			return;
		}
		e.setCancelled(true);
	}
}
