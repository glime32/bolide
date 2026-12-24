package bolide;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/** Keeps the pit untouched, so that putting the ground back never loses or duplicates anything. */
final class Guard implements Listener {

    private final BolidePlugin plugin;
    private final NamespacedKey inside;

    Guard(BolidePlugin plugin) {
        this.plugin = plugin;
        inside = new NamespacedKey(plugin, "inside");
    }

    /** The ground may be back before they are: whoever leaves from the pit is looked at when they return. */
    @EventHandler
    public void quit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (guarded(p.getLocation().getBlock())) p.getPersistentDataContainer().set(inside, PersistentDataType.BOOLEAN, true);
    }

    @EventHandler
    public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!p.getPersistentDataContainer().has(inside)) return;
        p.getPersistentDataContainer().remove(inside);
        p.getScheduler().run(plugin, t -> Strike.liftOut(p), null);
    }

    private boolean guarded(Block b) {
        Strike s = plugin.strike();
        return s != null && s.guards(b);
    }

    private void keep(Block b, Cancellable e) {
        if (guarded(b)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void breaks(BlockBreakEvent e) {
        Strike s = plugin.strike();
        if (s == null || !s.guards(e.getBlock())) return;
        if (!s.minable(e.getBlock())) {
            e.setCancelled(true);
            if (s.phase() == Strike.Phase.HOT) e.getPlayer().sendActionBar(Messages.of("too-hot", Messages.time(s.secondsLeft())));
        } else if (!s.isOre(e.getBlock())) {
            e.setDropItems(false);
            e.setExpToDrop(0);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void broken(BlockBreakEvent e) {
        Strike s = plugin.strike();
        if (s != null && s.guards(e.getBlock())) s.mined(e.getPlayer(), e.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        keep(e.getBlock(), e);
        // the head of a bed can reach in from outside
        if (e instanceof BlockMultiPlaceEvent both) both.getReplacedBlockStates().forEach(s -> keep(s.getBlock(), e));
    }

    @EventHandler(ignoreCancelled = true)
    public void dispense(BlockDispenseEvent e) {
        if (e.getBlock().getBlockData() instanceof Directional d) keep(e.getBlock().getRelative(d.getFacing()), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void empty(PlayerBucketEmptyEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void fill(PlayerBucketFillEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void flow(BlockFromToEvent e) {
        keep(e.getToBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void burn(BlockBurnEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void ignite(BlockIgniteEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void fade(BlockFadeEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void form(BlockFormEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void spread(BlockSpreadEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void grow(BlockGrowEvent e) {
        keep(e.getBlock(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void tree(StructureGrowEvent e) {
        e.getBlocks().removeIf(b -> guarded(b.getBlock()));
    }

    @EventHandler(ignoreCancelled = true)
    public void mob(EntityChangeBlockEvent e) {
        if (!guarded(e.getBlock())) return;
        e.setCancelled(true);
        // sand falling in from above would vanish instead of landing
        if (e.getEntity() instanceof FallingBlock f && !e.getTo().isAir() && f.getDropItem())
            f.getWorld().dropItemNaturally(f.getLocation(), new ItemStack(f.getBlockData().getMaterial()));
    }

    @EventHandler(ignoreCancelled = true)
    public void explosion(EntityExplodeEvent e) {
        e.blockList().removeIf(this::guarded);
    }

    @EventHandler(ignoreCancelled = true)
    public void explosion(BlockExplodeEvent e) {
        e.blockList().removeIf(this::guarded);
    }

    @EventHandler(ignoreCancelled = true)
    public void push(BlockPistonExtendEvent e) {
        if (guarded(e.getBlock().getRelative(e.getDirection()))) e.setCancelled(true);
        piston(e.getBlocks(), e.getDirection(), e);
    }

    @EventHandler(ignoreCancelled = true)
    public void pull(BlockPistonRetractEvent e) {
        piston(e.getBlocks(), e.getDirection(), e);
    }

    private void piston(List<Block> moved, BlockFace direction, Cancellable e) {
        if (moved.stream().anyMatch(b -> guarded(b) || guarded(b.getRelative(direction)))) e.setCancelled(true);
    }
}
