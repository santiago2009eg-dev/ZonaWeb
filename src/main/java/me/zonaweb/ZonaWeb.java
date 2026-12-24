package me.zonaweb;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public class ZonaWeb extends JavaPlugin implements Listener {

    private static final int MAX_BLOQUES = 500_000;

    private record Zona(String tipo, String mundo, int x1, int y1, int z1, int x2, int y2, int z2) {
        boolean contiene(Block b) {
            return b.getWorld().getName().equals(mundo)
                    && b.getX() >= x1 && b.getX() <= x2
                    && b.getY() >= y1 && b.getY() <= y2
                    && b.getZ() >= z1 && b.getZ() <= z2;
        }
    }

    private final Map<String, Zona> zonas = new HashMap<>();
    private final Map<UUID, Location> pos1 = new HashMap<>();
    private final Map<UUID, Location> pos2 = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        cargar();
        getServer().getPluginManager().registerEvents(this, this);
        // 1200 ticks = 1 minuto
        getServer().getScheduler().runTaskTimer(this, this::limpiar, 1200L, 1200L);
    }

    private void cargar() {
        ConfigurationSection s = getConfig().getConfigurationSection("zonas");
        if (s == null) return;
        for (String n : s.getKeys(false)) {
            List<Integer> c = s.getIntegerList(n + ".coords");
            if (c.size() != 6) continue;
            zonas.put(n, new Zona(s.getString(n + ".tipo"), s.getString(n + ".mundo"),
                    c.get(0), c.get(1), c.get(2), c.get(3), c.get(4), c.get(5)));
        }
    }

    // La zona bloqueada tiene prioridad sobre la arena
    private String tipoEn(Block b) {
        String tipo = null;
        for (Zona z : zonas.values()) {
            if (!z.contiene(b)) continue;
            if (z.tipo().equals("bloqueada")) return "bloqueada";
            tipo = z.tipo();
        }
        return tipo;
    }

    private boolean esRestringido(Material m) {
        return m == Material.COBWEB || Tag.WOOL.isTagged(m);
    }

    private boolean permitidoEnArena(Material m) {
        return m == Material.COBWEB || m == Material.MAGENTA_WOOL;
    }

    // HIGHEST: se ejecuta después de las protecciones y tiene la última palabra
    @EventHandler(priority = EventPriority.HIGHEST)
    public void alColocar(BlockPlaceEvent e) {
        Material m = e.getBlockPlaced().getType();
        if (!esRestringido(m)) return;
        String tipo = tipoEn(e.getBlockPlaced());
        if (tipo == null) return;

        if (tipo.equals("arena") && permitidoEnArena(m)) {
            e.setCancelled(false);
            e.setBuild(true);
        } else if (!e.getPlayer().hasPermission("zonaweb.bypass")) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(net.kyori.adventure.text.Component.text(
                    tipo.equals("arena") ? "Aquí solo lana magenta y telarañas"
                                         : "No puedes poner eso aquí"));
        }
    }

    // En la arena se pueden quitar telarañas y lana magenta aunque haya protección
    @EventHandler(priority = EventPriority.HIGHEST)
    public void alRomper(BlockBreakEvent e) {
        if (permitidoEnArena(e.getBlock().getType()) && "arena".equals(tipoEn(e.getBlock()))) {
            e.setCancelled(false);
        }
    }

    // Evita que otra protección bloquee el clic antes de colocar en la arena
    @EventHandler(priority = EventPriority.HIGHEST)
    public void alClic(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getItem() == null) return;
        if (!permitidoEnArena(e.getItem().getType()) || e.getClickedBlock() == null) return;
        Block destino = e.getClickedBlock().isReplaceable()
                ? e.getClickedBlock()
                : e.getClickedBlock().getRelative(e.getBlockFace());
        if ("arena".equals(tipoEn(destino))) {
            e.setUseItemInHand(Event.Result.ALLOW);
        }
    }

    // Telarañas creadas por entidades (efecto de tejido)
    @EventHandler(priority = EventPriority.HIGHEST)
    public void alCambiar(EntityChangeBlockEvent e) {
        if (e.getTo() == Material.COBWEB && "bloqueada".equals(tipoEn(e.getBlock()))) {
            e.setCancelled(true);
        }
    }

    private void limpiar() {
        for (Zona z : zonas.values()) {
            if (!z.tipo().equals("arena")) continue;
            World w = Bukkit.getWorld(z.mundo());
            if (w == null) continue;
            for (int x = z.x1(); x <= z.x2(); x++) {
                for (int zz = z.z1(); zz <= z.z2(); zz++) {
                    if (!w.isChunkLoaded(x >> 4, zz >> 4)) continue;
                    for (int y = z.y1(); y <= z.y2(); y++) {
                        Block b = w.getBlockAt(x, y, zz);
                        if (permitidoEnArena(b.getType()) && !"bloqueada".equals(tipoEn(b))) {
                            b.setType(Material.AIR, false);
                        }
                    }
                }
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Solo jugadores.");
            return true;
        }
        if (a.length == 0) return false;
        UUID id = p.getUniqueId();
        switch (a[0].toLowerCase()) {
            case "pos1" -> {
                pos1.put(id, p.getLocation());
                p.sendMessage("§aPosición 1 marcada.");
            }
            case "pos2" -> {
                pos2.put(id, p.getLocation());
                p.sendMessage("§aPosición 2 marcada.");
            }
            case "crear" -> crear(p, a);
            case "borrar" -> {
                if (a.length < 2 || zonas.remove(a[1].toLowerCase()) == null) {
                    p.sendMessage("§cEsa zona no existe.");
                } else {
                    getConfig().set("zonas." + a[1].toLowerCase(), null);
                    saveConfig();
                    p.sendMessage("§aZona borrada.");
                }
            }
            case "lista" -> zonas.forEach((n, z) -> p.sendMessage("§e" + n + " §7(" + z.tipo() + ", " + z.mundo() + ")"));
            case "limpiar" -> {
                limpiar();
                p.sendMessage("§aArenas limpiadas.");
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void crear(Player p, String[] a) {
        if (a.length < 3 || !a[1].matches("[A-Za-z0-9_-]+")
                || !(a[2].equalsIgnoreCase("bloqueada") || a[2].equalsIgnoreCase("arena"))) {
            p.sendMessage("§cUso: /zona crear <nombre> <bloqueada|arena>");
            return;
        }
        Location l1 = pos1.get(p.getUniqueId());
        Location l2 = pos2.get(p.getUniqueId());
        if (l1 == null || l2 == null || !l1.getWorld().equals(l2.getWorld())) {
            p.sendMessage("§cMarca pos1 y pos2 en el mismo mundo.");
            return;
        }
        String nombre = a[1].toLowerCase();
        String tipo = a[2].toLowerCase();
        Zona z = new Zona(tipo, l1.getWorld().getName(),
                Math.min(l1.getBlockX(), l2.getBlockX()), Math.min(l1.getBlockY(), l2.getBlockY()),
                Math.min(l1.getBlockZ(), l2.getBlockZ()), Math.max(l1.getBlockX(), l2.getBlockX()),
                Math.max(l1.getBlockY(), l2.getBlockY()), Math.max(l1.getBlockZ(), l2.getBlockZ()));
        long volumen = (long) (z.x2() - z.x1() + 1) * (z.y2() - z.y1() + 1) * (z.z2() - z.z1() + 1);
        if (tipo.equals("arena") && volumen > MAX_BLOQUES) {
            p.sendMessage("§cArena demasiado grande (máximo " + MAX_BLOQUES + " bloques).");
            return;
        }
        zonas.put(nombre, z);
        String ruta = "zonas." + nombre;
        getConfig().set(ruta + ".tipo", tipo);
        getConfig().set(ruta + ".mundo", z.mundo());
        getConfig().set(ruta + ".coords", List.of(z.x1(), z.y1(), z.z1(), z.x2(), z.y2(), z.z2()));
        saveConfig();
        p.sendMessage("§aZona " + nombre + " creada (" + tipo + ").");
    }
}
