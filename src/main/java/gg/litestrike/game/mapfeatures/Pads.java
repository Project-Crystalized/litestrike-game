package gg.litestrike.game.mapfeatures;

import gg.litestrike.game.Litestrike;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;

class LaunchPadListener implements Listener {
	private static final double LAUNCH_PAD_HORIZONTAL_SPEED = 1.8;
	private static final double LAUNCH_PAD_VERTICAL_SPEED = 0.6;

	private final MapFeatures features;
	private final Set<UUID> locked = new HashSet<>();

	LaunchPadListener(MapFeatures features) {
		this.features = features;
	}

	@EventHandler
	public void onPlayerMove(PlayerMoveEvent e) {
		Player p = e.getPlayer();
		if (p.getWorld() != features.world) {
			return;
		}
		if (p.getGameMode() == GameMode.SPECTATOR) {
			locked.remove(p.getUniqueId());
			return;
		}
		Block block_under = p.getLocation().getBlock().getRelative(BlockFace.DOWN);
		if (block_under.getType() == features.launch_pad_block) {
			if (!locked.add(p.getUniqueId())) {
				return;
			}
			p.playSound(Sound.sound(Key.key("crystalized:effect.hazard_positive"), Sound.Source.AMBIENT, 1f, 1f));
			p.setVelocity(p.getLocation().getDirection().multiply(2));
			if (p.getPing() > 180) {
				MapFeatures.fall_protect_player(p, Litestrike.getInstance().gameConfig.launchPadHighPingProtection);
			} else {
				MapFeatures.fall_protect_player(p, Litestrike.getInstance().gameConfig.launchPadProtection);
			}
		} else {
			locked.remove(p.getUniqueId());
		}
	}
}

class LeviPadListener implements Listener {
	private final MapFeatures features;

	LeviPadListener(MapFeatures features) {
		this.features = features;
	}

	@EventHandler
	public void onPlayerMove(PlayerMoveEvent e) {
		Player p = e.getPlayer();
		if (p.getWorld() != features.world) {
			return;
		}
		if (p.getGameMode() == GameMode.SPECTATOR)
			return;
		Block block_under = p.getLocation().getBlock().getRelative(BlockFace.DOWN);
		if (block_under.getType() == features.levi_pad_block && !(p.hasPotionEffect(PotionEffectType.LEVITATION))) {
			p.playSound(Sound.sound(Key.key("crystalized:effect.hazard_positive"), Sound.Source.AMBIENT, 1f, 1f));
			p.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, (55), 2));
			MapFeatures.fall_protect_player(p, Litestrike.getInstance().gameConfig.leviPadProtection);
		}
	}
}

class AutoJumpPadListener implements Listener {
	private final MapFeatures features;
	private final Set<UUID> locked = new HashSet<>();

	AutoJumpPadListener(MapFeatures features) {
		this.features = features;
	}

	@EventHandler
	public void onPlayerMove(PlayerMoveEvent e) {
		Player p = e.getPlayer();
		if (p.getWorld() != features.world) {
			return;
		}
		if (p.getGameMode() == GameMode.SPECTATOR) {
			locked.remove(p.getUniqueId());
			return;
		}
		Block block_under = p.getLocation().getBlock().getRelative(BlockFace.DOWN);
		if (block_under.getType() != features.auto_jump_pad_block) {
			locked.remove(p.getUniqueId());
			return;
		}
		if (p.getVelocity().getY() > 0 || !locked.add(p.getUniqueId())) {
			return;
		}
		p.setVelocity(p.getVelocity().add(new Vector(0, 1.32, 0)));
		p.playSound(Sound.sound(Key.key("crystalized:effect.hazard_positive"), Sound.Source.AMBIENT, 1f, 1f));
		MapFeatures.fall_protect_player(p, Litestrike.getInstance().gameConfig.autoJumpPadProtection);
	}
}

class JumpPadListener implements Listener {
	private final MapFeatures features;

	JumpPadListener(MapFeatures features) {
		this.features = features;
	}

	@EventHandler
	public void onPlayerMove(PlayerMoveEvent e) {
		Player p = e.getPlayer();
		if (p.getWorld() != features.world) {
			return;
		}
		if (p.getGameMode() == GameMode.SPECTATOR)
			return;
		Block block_under = p.getLocation().getBlock().getRelative(BlockFace.DOWN);
		if (block_under.getType() == features.jump_pad_block && !(p.hasPotionEffect(PotionEffectType.JUMP_BOOST))) {
			p.playSound(Sound.sound(Key.key("crystalized:effect.hazard_positive"), Sound.Source.AMBIENT, 1f, 1f));
			p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, (20), 7));
			MapFeatures.fall_protect_player(p, Litestrike.getInstance().gameConfig.jumpPadProtection);
		}
	}
}
