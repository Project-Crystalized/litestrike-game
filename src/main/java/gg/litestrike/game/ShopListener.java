package gg.litestrike.game;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import gg.litestrike.game.LSItem.ItemCategory;
import org.geysermc.floodgate.api.FloodgateApi;

import static net.kyori.adventure.text.format.NamedTextColor.RED;
import static org.bukkit.event.block.Action.RIGHT_CLICK_AIR;
import static org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK;

public class ShopListener implements Listener {

	@EventHandler
	public void openShop(PlayerInteractEvent event) {
		if (event.getAction() == RIGHT_CLICK_AIR || event.getAction() == RIGHT_CLICK_BLOCK) {
			Player p = event.getPlayer();
			if (p.getInventory().getItemInMainHand().getType() == Material.EMERALD) {
				GameController gc = Litestrike.getInstance().game_of(p);
				if (gc == null) {
					return;
				}
				Shop s = gc.getShop(p);
				if (s == null) {
					return;
				}
				s.open_shop();
			}
		}
	}

	@EventHandler
	public void buyItem(InventoryClickEvent event) {
		if (!(event.getWhoClicked() instanceof Player p)) {
			return;
		}
		GameController gc = Litestrike.getInstance().game_of(p);
		if (gc == null || gc.round_state != GameController.RoundState.PreRound) {
			return;
		}
		Shop s = gc.getShop(p);
		if (s == null) {
			return;
		}

		if (event.getInventory() != s.currentView) {
			return;
		}
		event.setCancelled(true);

		if (event.isRightClick()) {
			undoBuy(event.getCurrentItem(), p, event.getSlot(), gc);
			return;
		}

		buyItem(p, event.getCurrentItem(), event.getSlot(), gc, s);
	}

	@EventHandler
	public void onItemPickup(EntityPickupItemEvent e) {
		if (e.getEntity() instanceof Player p) {
			GameController gc = Litestrike.getInstance().game_of(p);
			if (gc == null) {
				return;
			}
			// achievement shit, not giving but setup for ls_onlyweapons
			PlayerData pd = gc.playerDataManager.get(p);
			if (pd == null) {
				Bukkit.getLogger().warning("skipped pickup handler for '" + p.getName()
						+ "', no player data found, is this player part of the current game?");
				return;
			}
			switch (e.getItem().getItemStack().getType()) {
				case GOLDEN_APPLE,
						POTION, SPLASH_POTION, LINGERING_POTION -> {
					pd.eligibleForOnlyWeaponsAchievement = false;
				}
				default -> {
				}
			}
		}
	}

	public static void buyItem(Player p, ItemStack clickedItem, int slot, GameController gc, Shop s) {
		LSItem clicked_item = null;
		for (LSItem lsitem : LSItem.shopItems) {
			if (lsitem.slot == null || lsitem.slot != slot) {
				continue;
			}
			if (lsitem.categ == ItemCategory.Defuser && gc.teams.get_team(p) != Team.Breaker) {
				continue;
			}
			clicked_item = lsitem;
			break;
		}
		if (clicked_item == null) {
			return;
		}
		// if the item is not ammunition and also not a consumable, and we already have
		// it, then we cant buy it
		if (clicked_item.categ != ItemCategory.Ammunition && clicked_item.categ != ItemCategory.Consumable
				&& s.alreadyHasThis(clicked_item.item)) {
			p.sendMessage(Component.translatable("crystalized.game.litestrike.shop.have_already").color(RED));
			p.playSound(Sound.sound(Key.key("entity.villager.no"), Sound.Source.AMBIENT, 1, 1));
			return;
		}

		// Here it will get the amount of apples bought, if no apples bought in this
		// round buying sesion then returns 0
		// Warning: It will reset per round so technicly you can buy more apples if you
		// saved them up, but that is fair.
		int applesBought = s.consAndAmmoCount.getOrDefault(clicked_item, 0);
		if (clicked_item.item.getType() == Material.GOLDEN_APPLE && applesBought >= 3) {
			p.sendMessage(Component.translatable("crystalized.game.litestrike.shop.enough", RED));
			p.playSound(Sound.sound(Key.key("entity.villager.no"), Sound.Source.AMBIENT, 1, 1));
			return;
		}
		// check that we have enough money
		if (!gc.playerDataManager.get(p).removeMoney(clicked_item.price)) {
			p.sendMessage(Component.translatable("crystalized.game.litestrike.shop.cant_afford").color(RED));
			p.playSound(Sound.sound(Key.key("entity.villager.no"), Sound.Source.AMBIENT, 1, 1));
			return;
		}

		// remove items of same categ from inv
		if (clicked_item.categ != ItemCategory.Ammunition && clicked_item.categ != ItemCategory.Consumable
				&& clicked_item.categ != ItemCategory.Armor) {
			int cont = s.findInvIndex(clicked_item.categ);
			if (cont == -1) {
				Bukkit.getLogger().severe("tried to get a -1 index for item: " + clicked_item.item.getType());
			}
			p.getInventory().clear(cont);
		}

		if (clicked_item.categ != ItemCategory.Ammunition && clicked_item.categ != ItemCategory.Consumable) {
			if (s.previousEquip.get(clicked_item.categ) != null) {
				s.previousEquip.replace(clicked_item.categ, s.currentEquip.get(clicked_item.categ));
			} else {
				s.previousEquip.put(clicked_item.categ, s.currentEquip.get(clicked_item.categ));
			}
			s.currentEquip.replace(clicked_item.categ, clicked_item);
		} else {
			int i = s.consAndAmmoCount.get(clicked_item);
			s.consAndAmmoCount.remove(clicked_item);
			s.consAndAmmoCount.put(clicked_item, i + 1);
		}

		if (clicked_item.categ == ItemCategory.Armor) {
			p.getInventory().setChestplate(clicked_item.item.clone());
		} else {
			// underdog
			if (LSItem.is_underdog_sword(clicked_item.item)) {
				p.getInventory().addItem(LSItem.do_underdog_sword(gc, gc.teams.get_team(p)));
			} else {
				// Code for apples was here before, moved up before money deduction to ensure it
				// ain't stolen.

				// Made sure this is set to clone, to prevent the arrow ocasionaly being re
				// written to be 1 in the shop
				// Cloning is safter than direcly putting it into the inventory
				p.getInventory().addItem(clicked_item.item.clone());
			}
		}
		p.playSound(Sound.sound(Key.key("block.note_block.harp"), Sound.Source.AMBIENT, 1, 5));
		if (!FloodgateApi.getInstance().isFloodgatePlayer(p.getUniqueId())) s.open_shop(); //already done elsewhere
		s.shopLog.add(clicked_item);

		// achievement shit, not giving but setup for ls_onlyweapons
		PlayerData pd = gc.playerDataManager.get(p);
		switch (clicked_item.item.getType()) {
			case GOLDEN_APPLE,
				 POTION, SPLASH_POTION, LINGERING_POTION,
				 IRON_CHESTPLATE, DIAMOND_CHESTPLATE -> {
				pd.eligibleForOnlyWeaponsAchievement = false;
			}
			default -> {
			}
		}
	}

	public static void undoBuy(ItemStack item, Player p, int slot, GameController gc) {
		Shop s = gc.getShop(p);
		LSItem lsitem = null;

		for (LSItem lsi : LSItem.shopItems) {
			// find corresponding LSItem to the item clicked by slot
			if (lsi.slot == null) {
				continue;
			}

			if (lsi.slot.equals(slot) && (lsi.item.getType() == item.getType())) {
				lsitem = lsi;
				break;
			}
		}

		if (lsitem == null) {
			return;
		}

		int invSlot = s.findInvIndex(lsitem.item);

		// go through the players inv and find the item we want to sell
		if (!(s.alreadyHasThis(lsitem.item))) {
			return;
		}

		if (p.getInventory().getItem(invSlot) == null) {
			return;
		}

		Inventory inv = p.getInventory();

		// check what ItemCategory it is and find the item
		if (lsitem.categ != LSItem.ItemCategory.Consumable && lsitem.categ != LSItem.ItemCategory.Ammunition) {
			if (s.previousEquip.get(lsitem.categ) == null) {
				return;
			}
			s.currentEquip.replace(lsitem.categ, s.previousEquip.get(lsitem.categ));
			if (LSItem.is_underdog_sword(s.previousEquip.get(lsitem.categ).item)) {
				inv.setItem(invSlot, LSItem.do_underdog_sword(gc, gc.teams.get_team(p)));
			} else {
				// Also made sure this is cloning as well, to prevent potential arrow over
				// writting due to this
				// Again cloning is safer than directly putting stuff in
				inv.setItem(invSlot, s.previousEquip.get(lsitem.categ).item.clone());
			}
			s.previousEquip.remove(lsitem.categ);
		} else {
			if (s.consAndAmmoCount.getOrDefault(lsitem, 0) <= 0) {
				return;
			}
			s.consAndAmmoCount.put(lsitem, s.consAndAmmoCount.get(lsitem) - 1);

			ItemStack item_in_slot = inv.getItem(invSlot);
			if (item_in_slot.getAmount() - lsitem.item.getAmount() < 0) {
				return;
			}
			item_in_slot.setAmount(item_in_slot.getAmount() - lsitem.item.getAmount());
			inv.setItem(invSlot, item_in_slot);
		}
		if (!Litestrike.getInstance().gameConfig.freeShop) {
			gc.playerDataManager.get(p).giveMoneyBack(lsitem.price);
		}
		s.open_shop();
		p.playSound(Sound.sound(Key.key("block.note_block.harp"), Sound.Source.AMBIENT, 1, 3));

		for (int i = 0; i < s.shopLog.size(); i++) {
			if (s.shopLog.get(i) == lsitem) {
				s.shopLog.remove(i);
			}
		}
	}

	public static String identifyItemModel(ItemStack item) {
		if (item.hasItemMeta()) {
			if (item.getItemMeta().hasItemModel()) {
				return item.getItemMeta().getItemModel().toString();
			} else {
				return null;
			}
		} else {
			return null;
		}
	}
}
