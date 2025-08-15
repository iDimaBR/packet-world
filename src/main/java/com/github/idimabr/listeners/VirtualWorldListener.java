package com.github.idimabr.listeners;

import com.github.idimabr.PacketWorld;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.LightData;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import java.util.BitSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class VirtualWorldListener implements PacketListener {

    private final Plugin plugin;
    private final Map<UUID, WorldGenerator> playerWorlds = new ConcurrentHashMap<>();
    private final Map<String, Column> chunkCache = new ConcurrentHashMap<>();
    private static final int MAX_CACHE_SIZE = 1000;

    public VirtualWorldListener(Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.CHUNK_DATA) return;

        Player player = event.getPlayer();
        if (player == null) return;

        if (!PacketWorld.EMPTY_WORLD.equalsIgnoreCase(player.getWorld().getName())) return;

        WrapperPlayServerChunkData original = new WrapperPlayServerChunkData(event);
        int chunkX = original.getColumn().getX();
        int chunkZ = original.getColumn().getZ();
        WorldGenerator generator = getOrCreatePlayerWorld(player.getUniqueId());

        try {
            Column virtualChunk = generateVirtualChunk(chunkX, chunkZ, generator);
            WrapperPlayServerChunkData virtualChunkPacket = new WrapperPlayServerChunkData(virtualChunk);
            virtualChunkPacket.setLightData(createBasicLightData());

            event.setCancelled(true);
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, virtualChunkPacket);

        } catch (Exception e) {
            plugin.getLogger().warning("Erro ao gerar chunk virtual: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Envia um chunk virtual diretamente para o jogador
     */
    public void sendVirtualChunkToPlayer(Player player, int chunkX, int chunkZ) {
        WorldGenerator generator = getOrCreatePlayerWorld(player.getUniqueId());

        try {
            Column virtualChunk = generateVirtualChunk(chunkX, chunkZ, generator);
            WrapperPlayServerChunkData chunkPacket = new WrapperPlayServerChunkData(virtualChunk);
            chunkPacket.setLightData(createBasicLightData());

            PacketEvents.getAPI().getPlayerManager().sendPacket(player, chunkPacket);

        } catch (Exception e) {
            plugin.getLogger().warning("Erro ao enviar chunk virtual (" + chunkX + ", " + chunkZ + ") para " + player.getName() + ": " + e.getMessage());
        }
    }

    private WorldGenerator getOrCreatePlayerWorld(UUID playerId) {
        return playerWorlds.computeIfAbsent(playerId, uuid -> new WorldGenerator(uuid.hashCode()));
    }

    private Column generateVirtualChunk(int chunkX, int chunkZ, WorldGenerator generator) {
        String chunkKey = chunkX + ":" + chunkZ + ":" + generator.getSeed();
        Column cached = chunkCache.get(chunkKey);
        if (cached != null) {
            return cached;
        }

        BaseChunk[] chunks = new BaseChunk[24];
        for (int sectionY = -4; sectionY < 20; sectionY++) {
            BaseChunk section = createChunkSection();
            populateChunkSection(section, chunkX, chunkZ, sectionY, generator);
            chunks[sectionY + 4] = section;
        }

        TileEntity[] tileEntities = new TileEntity[0];
        Column column = new Column(chunkX, chunkZ, true, chunks, tileEntities);
        if (chunkCache.size() < MAX_CACHE_SIZE) {
            chunkCache.put(chunkKey, column);
        }

        return column;
    }

    private BaseChunk createChunkSection() {
        try {
            Class<?> chunkClass = Class.forName("com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18");
            return (BaseChunk) chunkClass.getDeclaredConstructor().newInstance();
        } catch (Exception e1) {
            try {
                Class<?> chunkClass = Class.forName("com.github.retrooper.packetevents.protocol.world.chunk.impl.v1_16.Chunk_v1_16");
                return (BaseChunk) chunkClass.getDeclaredConstructor().newInstance();
            } catch (Exception e2) {
                plugin.getLogger().severe("Não foi possível encontrar classe de chunk compatível!");
                throw new RuntimeException("Chunk class not found", e2);
            }
        }
    }

    private void populateChunkSection(BaseChunk section, int chunkX, int chunkZ, int sectionY, WorldGenerator generator) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int globalX = chunkX * 16 + x;
                int globalZ = chunkZ * 16 + z;

                for (int y = 0; y < 16; y++) {
                    int globalY = sectionY * 16 + y;
                    WrappedBlockState blockState = generator.getBlockAt(globalX, globalY, globalZ);

                    if (blockState != null) {
                        section.set(x, y, z, blockState);
                    }
                }
            }
        }
    }

    private LightData createBasicLightData() {
        LightData lightData = new LightData();

        int sections = 24;

        BitSet skyLightMask = new BitSet(sections);
        BitSet blockLightMask = new BitSet(sections);
        BitSet emptySkyLightMask = new BitSet(sections);
        BitSet emptyBlockLightMask = new BitSet(sections);

        for (int i = 0; i < sections; i++) {
            skyLightMask.set(i, true);
            emptySkyLightMask.set(i, false);
            emptyBlockLightMask.set(i, true);
        }

        lightData.setSkyLightMask(skyLightMask);
        lightData.setBlockLightMask(blockLightMask);
        lightData.setEmptySkyLightMask(emptySkyLightMask);
        lightData.setEmptyBlockLightMask(emptyBlockLightMask);

        byte[][] skyLightArrays = new byte[sections][2048];
        byte[][] blockLightArrays = new byte[sections][2048];

        for (int i = 0; i < sections; i++) {
            for (int j = 0; j < 2048; j++) {
                skyLightArrays[i][j] = (byte) 0xFF;
                blockLightArrays[i][j] = 0;
            }
        }

        lightData.setSkyLightArray(skyLightArrays);
        lightData.setBlockLightArray(blockLightArrays);

        return lightData;
    }

    public void removePlayerWorld(UUID playerId) {
        playerWorlds.remove(playerId);
        plugin.getLogger().info("[VirtualWorld] Mundo removido para jogador: " + playerId);
    }

    public void clearCache() {
        chunkCache.clear();
        plugin.getLogger().info("[VirtualWorld] Cache de chunks limpo");
    }

    private static class WorldGenerator {
        private final OpenSimplexNoise heightNoise;
        private final int seed;
        private static final int BASE_HEIGHT = 64;
        private static final int HEIGHT_VARIATION = 20;

        public WorldGenerator(int seed) {
            this.seed = seed;
            this.heightNoise = new OpenSimplexNoise(seed);
        }

        public int getSeed() {
            return seed;
        }

        public WrappedBlockState getBlockAt(int x, int y, int z) {
            if (y <= 0) {
                return WrappedBlockState.getDefaultState(StateTypes.BEDROCK.createBlockState().getType());
            }
            if (y <= 3) {
                return WrappedBlockState.getDefaultState(StateTypes.BEDROCK.createBlockState().getType());
            }

            double noiseValue = heightNoise.eval(x * 0.02, z * 0.02);
            int terrainHeight = BASE_HEIGHT + (int)(noiseValue * HEIGHT_VARIATION);

            terrainHeight = Math.max(terrainHeight, 10);
            if (y <= terrainHeight) {
                return WrappedBlockState.getDefaultState(StateTypes.STONE.createBlockState().getType());
            }

            return null;
        }
    }

    private static class OpenSimplexNoise {
        private final SimplexNoiseOctave[] octaves;
        private final double[] frequencies;
        private final double[] amplitudes;
        private final int numOctaves = 4;
        private final double persistence = 0.5;

        public OpenSimplexNoise(int seed) {
            octaves = new SimplexNoiseOctave[numOctaves];
            frequencies = new double[numOctaves];
            amplitudes = new double[numOctaves];

            for (int i = 0; i < numOctaves; i++) {
                octaves[i] = new SimplexNoiseOctave(seed + i);
                frequencies[i] = Math.pow(2, i);
                amplitudes[i] = Math.pow(persistence, numOctaves - i);
            }
        }

        public double eval(double x, double z) {
            double result = 0;
            for (int i = 0; i < octaves.length; i++) {
                result += octaves[i].noise2D(x * frequencies[i], z * frequencies[i]) * amplitudes[i];
            }
            return result;
        }
    }

    private static class SimplexNoiseOctave {
        private final int[] perm;
        private final int[] permMod12;

        public SimplexNoiseOctave(int seed) {
            perm = new int[512];
            permMod12 = new int[512];

            int[] p = new int[256];
            for (int i = 0; i < 256; i++) p[i] = i;

            for (int i = 255; i > 0; i--) {
                int j = (seed + i) % (i + 1);
                seed = (seed * 1103515245 + 12345) & 0x7fffffff;
                int tmp = p[i]; p[i] = p[j]; p[j] = tmp;
            }

            for (int i = 0; i < 512; i++) {
                perm[i] = p[i & 255];
                permMod12[i] = perm[i] % 12;
            }
        }

        public double noise2D(double xin, double yin) {
            double n0, n1, n2;
            double s = (xin + yin) * F2;
            int i = fastfloor(xin + s);
            int j = fastfloor(yin + s);
            double t = (i + j) * G2;
            double X0 = i - t;
            double Y0 = j - t;
            double x0 = xin - X0;
            double y0 = yin - Y0;

            int i1, j1;
            if (x0 > y0) { i1 = 1; j1 = 0; }
            else { i1 = 0; j1 = 1; }

            double x1 = x0 - i1 + G2;
            double y1 = y0 - j1 + G2;
            double x2 = x0 - 1.0 + 2.0 * G2;
            double y2 = y0 - 1.0 + 2.0 * G2;

            int ii = i & 255;
            int jj = j & 255;
            int gi0 = permMod12[ii + perm[jj]];
            int gi1 = permMod12[ii + i1 + perm[jj + j1]];
            int gi2 = permMod12[ii + 1 + perm[jj + 1]];

            double t0 = 0.5 - x0*x0 - y0*y0;
            if (t0 < 0) n0 = 0.0;
            else { t0 *= t0; n0 = t0 * t0 * dot(grad3[gi0], x0, y0); }

            double t1 = 0.5 - x1*x1 - y1*y1;
            if (t1 < 0) n1 = 0.0;
            else { t1 *= t1; n1 = t1 * t1 * dot(grad3[gi1], x1, y1); }

            double t2 = 0.5 - x2*x2 - y2*y2;
            if (t2 < 0) n2 = 0.0;
            else { t2 *= t2; n2 = t2 * t2 * dot(grad3[gi2], x2, y2); }

            return 70.0 * (n0 + n1 + n2);
        }

        private static int fastfloor(double x) {
            int xi = (int)x;
            return x < xi ? xi - 1 : xi;
        }

        private static double dot(int[] g, double x, double y) {
            return g[0] * x + g[1] * y;
        }

        private static final double F2 = 0.5 * (Math.sqrt(3.0) - 1.0);
        private static final double G2 = (3.0 - Math.sqrt(3.0)) / 6.0;

        private static final int[][] grad3 = {{1,1,0},{-1,1,0},{1,-1,0},{-1,-1,0},
                {1,0,1},{-1,0,1},{1,0,-1},{-1,0,-1},{0,1,1},{0,-1,1},{0,1,-1},{0,-1,-1}};
    }
}