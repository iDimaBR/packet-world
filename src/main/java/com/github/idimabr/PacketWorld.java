package com.github.idimabr;

import com.github.idimabr.listeners.VirtualWorldListener;
import com.github.idimabr.models.VoidGenerator;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class PacketWorld extends JavaPlugin implements Listener {

    public static final String EMPTY_WORLD = "packet_world";
    private VirtualWorldListener virtualWorldListener;
    private final ConcurrentMap<UUID, Boolean> loadingPlayers = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        getLogger().info("PacketWorld iniciando...");

        Bukkit.getPluginManager().registerEvents(this, this);
        createVoidWorld();

        virtualWorldListener = new VirtualWorldListener(this);
        PacketEvents.getAPI().getEventManager().registerListener(virtualWorldListener, PacketListenerPriority.HIGH);

        new BukkitRunnable() {
            @Override
            public void run() {
                if (virtualWorldListener != null) {
                    virtualWorldListener.clearCache();
                }
            }
        }.runTaskTimerAsynchronously(this, 6000L, 6000L);

        getLogger().info("PacketWorld carregado com sucesso!");
    }

    @Override
    public void onDisable() {
        if (virtualWorldListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterAllListeners();
        }
        loadingPlayers.clear();
        getLogger().info("PacketWorld descarregado!");
    }

    private void createVoidWorld() {
        World world = Bukkit.getWorld(EMPTY_WORLD);
        if (world == null) {
            getLogger().info("Criando mundo vazio: " + EMPTY_WORLD);

            WorldCreator creator = new WorldCreator(EMPTY_WORLD);
            creator.generator(new VoidGenerator());
            world = creator.createWorld();

            if (world != null) {
                world.setSpawnFlags(false, false);
                world.setKeepSpawnInMemory(false);
                world.setAutoSave(false);

                Location spawn = new Location(world, 0, 120, 0);
                world.setSpawnLocation(spawn);

                getLogger().info("Mundo vazio criado com sucesso!");
            } else {
                getLogger().severe("Falha ao criar mundo vazio!");
            }
        } else {
            getLogger().info("Mundo vazio já existe: " + EMPTY_WORLD);
            Location spawn = new Location(world, 0, 120, 0);
            world.setSpawnLocation(spawn);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();

        // Marca que o jogador está carregando
        loadingPlayers.put(playerId, true);

        // Teleporta para o mundo vazio em posição temporária alta
        World world = Bukkit.getWorld(EMPTY_WORLD);
        if (world != null) {
            Location tempLocation = new Location(world, 0, 120, 0);
            player.teleport(tempLocation);
            player.setGameMode(GameMode.CREATIVE);
            player.setFlying(true);
            player.sendMessage("§eCarregando mundo virtual... Aguarde um momento.");
        }

        // Envia chunks virtuais diretamente via packets
        new BukkitRunnable() {
            @Override
            public void run() {
                try {
                    sendVirtualChunksToPlayer(player);

                    // Depois que os chunks virtuais são enviados, teleporta para posição final
                    new BukkitRunnable() {
                        @Override
                        public void run() {
                            if (player.isOnline() && loadingPlayers.containsKey(playerId)) {
                                Location finalLocation = new Location(world, 0, 120, 0);
                                player.teleport(finalLocation);
                                player.setFlying(false); // Desativa voo se quiser
                                player.sendMessage("§aBem-vindo ao mundo virtual! Cada jogador tem sua própria versão do mundo.");
                                loadingPlayers.remove(playerId);
                            }
                        }
                    }.runTask(PacketWorld.this);

                } catch (Exception e) {
                    getLogger().warning("Erro ao enviar chunks virtuais para " + player.getName() + ": " + e.getMessage());
                    e.printStackTrace();

                    // Fallback em caso de erro
                    new BukkitRunnable() {
                        @Override
                        public void run() {
                            if (player.isOnline()) {
                                Location fallbackLocation = new Location(world, 0, 120, 0);
                                player.teleport(fallbackLocation);
                                player.sendMessage("§eBem-vindo ao mundo virtual!");
                                loadingPlayers.remove(playerId);
                            }
                        }
                    }.runTask(PacketWorld.this);
                }
            }
        }.runTaskAsynchronously(this);
    }

    /**
     * Envia chunks virtuais diretamente para o jogador via packets
     */
    private void sendVirtualChunksToPlayer(Player player) {
        if (!player.isOnline() || virtualWorldListener == null) return;

        getLogger().info("Enviando chunks virtuais para " + player.getName());

        int radius = 3;

        for (int chunkX = -radius; chunkX <= radius; chunkX++) {
            for (int chunkZ = -radius; chunkZ <= radius; chunkZ++) {
                try {
                    virtualWorldListener.sendVirtualChunkToPlayer(player, chunkX, chunkZ);
                } catch (Exception e) {
                    getLogger().warning("Erro ao enviar chunk virtual (" + chunkX + ", " + chunkZ + "): " + e.getMessage());
                }
            }
        }

        getLogger().info("Chunks virtuais enviados para " + player.getName());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        loadingPlayers.remove(playerId);

        if (virtualWorldListener != null) {
            virtualWorldListener.removePlayerWorld(playerId);
        }
    }
}