package com.pvortex.wheel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.EulerAngle;

import java.time.Duration;
import java.util.*;

public class ChallengeWheelPlugin extends JavaPlugin implements Listener {

    private NamespacedKey wheelItemKey;
    private NamespacedKey wheelEntityKey;
    private final Map<UUID, Location> placedWheels = new HashMap<>();
    private final Map<Location, List<ArmorStand>> wheelParts = new HashMap<>();
    private final Set<UUID> frozenPlayers = new HashSet<>();
    private final Deque<String> recentChallenges = new ArrayDeque<>();
    private final Random random = new Random();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.wheelItemKey = new NamespacedKey(this, "wheel_item");
        this.wheelEntityKey = new NamespacedKey(this, "wheel_entity");
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (List<ArmorStand> stands : wheelParts.values()) {
            for (ArmorStand stand : stands) {
                if (stand.isValid()) stand.remove();
            }
        }
        wheelParts.clear();
        placedWheels.clear();
    }

    public ItemStack createWheelItem() {
        ItemStack item = new ItemStack(Material.LODESTONE);
        ItemMeta meta = item.getItemMeta();
        String rawName = getConfig().getString("settings.wheel-item-name", "عجلة الحظ الحقيقية");
        meta.displayName(Component.text(rawName.replace("&", "§"))
                .color(NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD));
        meta.lore(List.of(
                Component.text("اضغط كليك يمين لوضع العجلة في أي مكان", NamedTextColor.GRAY),
                Component.text("اضغط على العجلة لتدويرها (67 خيار)", NamedTextColor.YELLOW)
        ));
        meta.getPersistentDataContainer().set(wheelItemKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isWheelItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(wheelItemKey, PersistentDataType.BYTE);
    }

    private void spawnWheel(Player player, Location baseLoc) {
        Location center = baseLoc.clone().add(0.5, 0, 0.5);
        List<ArmorStand> parts = new ArrayList<>();

        // قاعدة العجلة
        ArmorStand base = (ArmorStand) center.getWorld().spawnEntity(center, EntityType.ARMOR_STAND);
        base.setVisible(false);
        base.setGravity(false);
        base.setMarker(false);
        base.setCustomNameVisible(true);
        base.customName(Component.text("🎡 عجلة الحظ").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        base.getPersistentDataContainer().set(wheelEntityKey, PersistentDataType.BYTE, (byte) 1);
        parts.add(base);

        // قرص العجلة الدوار
        ArmorStand spinner = (ArmorStand) center.getWorld().spawnEntity(center.clone().add(0, 1.1, 0), EntityType.ARMOR_STAND);
        spinner.setVisible(false);
        spinner.setGravity(false);
        spinner.setMarker(false);
        spinner.getEquipment().setHelmet(new ItemStack(Material.TARGET));
        spinner.getPersistentDataContainer().set(wheelEntityKey, PersistentDataType.BYTE, (byte) 1);
        parts.add(spinner);

        wheelParts.put(center, parts);
        placedWheels.put(player.getUniqueId(), center);
        player.sendMessage(Component.text("تم وضع عجلة الحظ! اضغط عليها لتدويرها.", NamedTextColor.GREEN));
    }

    private void removeWheel(Location center) {
        List<ArmorStand> parts = wheelParts.remove(center);
        if (parts != null) {
            for (ArmorStand stand : parts) {
                if (stand.isValid()) stand.remove();
            }
        }
        placedWheels.values().removeIf(loc -> loc.equals(center));
    }

    private void spinWheel(Player player, Location center) {
        List<ArmorStand> parts = wheelParts.get(center);
        if (parts == null || parts.size() < 2) {
            player.sendMessage(Component.text("العجلة غير موجودة في هذا المكان.", NamedTextColor.RED));
            return;
        }

        List<String> pool = getConfig().getStringList("challenges");
        if (pool.isEmpty()) {
            player.sendMessage(Component.text("قائمة التحديات فارغة في config.yml!", NamedTextColor.RED));
            return;
        }

        int totalTicks = Math.max(20, getConfig().getInt("settings.spin-ticks", 45));
        boolean freeze = getConfig().getBoolean("settings.freeze-player-during-spin", true);
        int preventRepeat = Math.max(0, getConfig().getInt("settings.prevent-repeat-last", 10));

        if (freeze) {
            frozenPlayers.add(player.getUniqueId());
        }

        ArmorStand spinner = parts.get(1);
        ArmorStand label = parts.get(0);

        new BukkitRunnable() {
            int tick = 0;
            String currentPick = pool.get(0);

            @Override
            public void run() {
                if (tick >= totalTicks) {
                    currentPick = pickChallenge(pool, preventRepeat);
                    label.customName(Component.text("✔ " + currentPick)
                            .color(NamedTextColor.GREEN)
                            .decorate(TextDecoration.BOLD));

                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
                    player.showTitle(Title.title(
                            Component.text("النتيجة!").color(NamedTextColor.GOLD),
                            Component.text(currentPick).color(NamedTextColor.AQUA),
                            Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))
                    ));
                    Bukkit.broadcast(Component.text(player.getName() + " حصل على: " + currentPick, NamedTextColor.YELLOW));

                    frozenPlayers.remove(player.getUniqueId());
                    cancel();
                    return;
                }

                // تباطؤ تدريجي للدوران والصوت
                int stepDelay = (tick < totalTicks * 0.6) ? 1 : (tick < totalTicks * 0.85 ? 2 : 4);
                if (tick % stepDelay == 0) {
                    currentPick = pool.get(random.nextInt(pool.size()));
                    spinner.setHeadPose(new EulerAngle(0, tick * 0.45, 0));
                    label.customName(Component.text("🎡 " + currentPick).color(NamedTextColor.YELLOW));
                    float pitch = 0.8f + ((float) tick / totalTicks) * 0.8f;
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, pitch);
                }
                tick++;
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private String pickChallenge(List<String> pool, int preventRepeat) {
        List<String> candidates = new ArrayList<>();
        for (String c : pool) {
            if (!recentChallenges.contains(c)) {
                candidates.add(c);
            }
        }
        if (candidates.isEmpty()) {
            candidates.addAll(pool);
        }
        String chosen = candidates.get(random.nextInt(candidates.size()));
        recentChallenges.addLast(chosen);
        while (recentChallenges.size() > preventRepeat) {
            recentChallenges.removeFirst();
        }
        return chosen;
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        if ((event.getAction() == Action.RIGHT_CLICK_BLOCK) && isWheelItem(item) && event.getClickedBlock() != null) {
            event.setCancelled(true);
            Location placeLoc = event.getClickedBlock().getLocation().add(0, 1, 0);
            spawnWheel(player, placeLoc);
        }
    }

    @EventHandler
    public void onEntityHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof ArmorStand stand)) return;
        if (!stand.getPersistentDataContainer().has(wheelEntityKey, PersistentDataType.BYTE)) return;
        event.setCancelled(true);

        if (event.getDamager() instanceof Player player) {
            Location center = findWheelCenter(stand.getLocation());
            if (center != null) {
                if (player.isSneaking() && player.hasPermission("challengewheel.admin")) {
                    removeWheel(center);
                    player.sendMessage(Component.text("تمت إزالة عجلة الحظ.", NamedTextColor.GRAY));
                } else {
                    spinWheel(player, center);
                }
            }
        }
    }

    private Location findWheelCenter(Location loc) {
        for (Location center : wheelParts.keySet()) {
            if (center.getWorld().equals(loc.getWorld()) && center.distanceSquared(loc) <= 4.0) {
                return center;
            }
        }
        return null;
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        if (!frozenPlayers.contains(event.getPlayer().getUniqueId())) return;
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getX() != to.getX() || from.getZ() != to.getZ()) {
            event.setTo(new Location(from.getWorld(), from.getX(), to.getY(), from.getZ(), to.getYaw(), to.getPitch()));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("wheel")) return false;

        if (args.length == 0) {
            sender.sendMessage(Component.text("الاستخدام: /wheel <give|spin|reload|remove>", NamedTextColor.YELLOW));
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "give" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("هذا الأمر للاعبين فقط.");
                    return true;
                }
                player.getInventory().addItem(createWheelItem());
                player.sendMessage(Component.text("تم إعطاؤك آيتم عجلة الحظ!", NamedTextColor.GREEN));
            }
            case "spin" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("هذا الأمر للاعبين فقط.");
                    return true;
                }
                Location center = placedWheels.get(player.getUniqueId());
                if (center == null) {
                    player.sendMessage(Component.text("ضع العجلة أولاً باستخدام الآيتم أو اضغط عليها.", NamedTextColor.RED));
                    return true;
                }
                spinWheel(player, center);
            }
            case "reload" -> {
                reloadConfig();
                sender.sendMessage(Component.text("تمت إعادة تحميل config.yml بنجاح.", NamedTextColor.GREEN));
            }
            case "remove" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("هذا الأمر للاعبين فقط.");
                    return true;
                }
                Location center = placedWheels.get(player.getUniqueId());
                if (center != null) {
                    removeWheel(center);
                    player.sendMessage(Component.text("تمت إزالة عجلتك.", NamedTextColor.GRAY));
                }
            }
            default -> sender.sendMessage(Component.text("أمر غير معروف. استخدم: give, spin, reload, remove", NamedTextColor.RED));
        }
        return true;
    }
}
