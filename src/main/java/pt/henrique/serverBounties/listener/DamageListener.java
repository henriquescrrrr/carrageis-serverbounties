package pt.henrique.serverbounties.listener;

import org.bukkit.Bukkit;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffectType;
import pt.henrique.serverbounties.ServerBounties;
import pt.henrique.serverbounties.manager.BountyManager;
import pt.henrique.serverbounties.manager.DamageTracker;
import pt.henrique.serverbounties.model.HitmanContract;
import pt.henrique.serverbounties.manager.HitmanManager;
import pt.henrique.serverbounties.notification.NotificationManager;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Feeds the DamageTracker on EntityDamageByEntityEvent, and on freeze damage from a
 * player's freezing potion.
 * Also shows bounty hit notification when a player hits a bounty target.
 */
public final class DamageListener implements Listener {

    private final ServerBounties plugin;
    private final DamageTracker damageTracker;
    private final BountyManager bountyManager;
    private final HitmanManager hitmanManager;
    private final NotificationManager notificationManager;

    /** Frozen player UUID → player whose freezing potion is on them. */
    private final Map<UUID, UUID> freezers = new HashMap<>();

    public DamageListener(ServerBounties plugin) {
        this.plugin = plugin;
        this.damageTracker = plugin.getDamageTracker();
        this.bountyManager = plugin.getBountyManager();
        this.hitmanManager = plugin.getHitmanManager();
        this.notificationManager = plugin.getNotificationManager();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player target)) return;

        Player attacker = resolveAttacker(event);

        if (attacker == null || attacker.equals(target)) return;

        double damage = event.getFinalDamage();
        if (damage <= 0) return;

        // Record damage for proportional bounty distribution
        damageTracker.recordDamage(target.getUniqueId(), attacker.getUniqueId(), damage);
        notifyHit(attacker, target);
    }

    /**
     * Freezing (26.4) is the only brewable effect that kills over time, and its damage
     * carries no attacker. Remember who applied it, for as long as it lasts.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFreezingChange(EntityPotionEffectEvent event) {
        if (!event.getModifiedType().equals(PotionEffectType.FREEZING)) return;
        if (!(event.getEntity() instanceof Player target)) return;

        if (event.getNewEffect() == null) {
            freezers.remove(target.getUniqueId());
            return;
        }
        // A weaker potion leaves the current effect, and its author, in place
        if (event.getOldEffect() != null && !event.isOverride()) return;

        Player attacker = resolveFreezer(event);
        if (attacker != null && !attacker.equals(target)) {
            freezers.put(target.getUniqueId(), attacker.getUniqueId());
        } else if (event.getOldEffect() == null) {
            freezers.remove(target.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFreezeDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FREEZE) return;
        if (!(event.getEntity() instanceof Player target)) return;

        UUID freezer = freezers.get(target.getUniqueId());
        if (freezer == null || !target.hasPotionEffect(PotionEffectType.FREEZING)) return;

        double damage = event.getFinalDamage();
        if (damage <= 0) return;

        damageTracker.recordDamage(target.getUniqueId(), freezer, damage);
        Player attacker = Bukkit.getPlayer(freezer);
        if (attacker != null) notifyHit(attacker, target);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        freezers.remove(event.getPlayer().getUniqueId());
    }

    private void notifyHit(Player attacker, Player target) {

        // Bounty hit notification (action bar)
        if (bountyManager.hasBounty(target.getUniqueId())) {
            long totalBounty = bountyManager.getTotalBounty(target.getUniqueId());
            notificationManager.showHitBountyNotification(attacker, target.getUniqueId(), totalBounty);
        }

        // Hitman contract hit notification (action bar)
        HitmanContract contract = hitmanManager.getActiveContractForHitmanOnTarget(
                attacker.getUniqueId(), target.getUniqueId());
        if (contract != null) {
            notificationManager.showHitContractNotification(attacker, target.getUniqueId(), contract.getCurrentAmount());
        }
    }

    /**
     * The player behind a freezing effect applied by a splash, a lingering cloud or a
     * tipped arrow; null for any other cause (drinking, commands, a Frostbite's hit).
     */
    private Player resolveFreezer(EntityPotionEffectEvent event) {
        return switch (event.getCause()) {
            case POTION_SPLASH, ARROW -> event.getSource() instanceof Player p ? p : null;
            case AREA_EFFECT_CLOUD -> event.getSource() instanceof AreaEffectCloud cloud
                    && cloud.getSource() instanceof Player p ? p : null;
            default -> null;
        };
    }

    /**
     * Resolve the actual player attacker from a damage event.
     * Handles direct hits, projectiles, wolves, TNT, etc.
     */
    private Player resolveAttacker(EntityDamageByEntityEvent event) {
        // Direct hit
        if (event.getDamager() instanceof Player p) {
            return p;
        }

        // Projectile (arrow, trident, etc.)
        if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }

        // Tamed wolf
        if (event.getDamager() instanceof org.bukkit.entity.Tameable tameable
                && tameable.isTamed()
                && tameable.getOwner() instanceof Player p) {
            return p;
        }

        // TNT ignited by player
        if (event.getDamager() instanceof org.bukkit.entity.TNTPrimed tnt
                && tnt.getSource() instanceof Player p) {
            return p;
        }

        return null;
    }
}

