package io.github.fxjcangku.worldseedlab.client.map;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * P48 Zero-Dependency Fluid Inertial Map Viewport & Dirty-Tile Ring Buffer for Fabric 26.2 / 26.3.
 *
 * <p>Architectural Rationale:
 * Third-party UI frameworks (e.g. owo-lib) suffer version-port lag on 26.3 and parent keyEvent bugs on 26.2.
 * This pure state & dirty-tile ring buffer pairs directly with Vanilla Blaze3D {@code NativeImage} /
 * {@code DynamicTexture} (in-game {@code F8} Liquid-Glass Screen) AND feeds an optional {@code 127.0.0.1}
 * loopback SSE stream without performing any disk I/O or world scans on the render thread.
 */
public final class FluidMapViewportController {

    public static final int TILE_CHUNKS = 16; // 16x16 chunks per GPU DynamicTexture tile (256x256 pixels at 1px/quart)
    private static final double FRICTION = 0.86;
    private static final double ZOOM_LERP = 0.22;

    private double centerX;
    private double centerZ;
    private double velocityX;
    private double velocityZ;
    private double zoom = 2.0;
    private double targetZoom = 2.0;
    private String activeDimension = "minecraft:overworld";

    private final ConcurrentHashMap<Long, int[]> dirtyTileArgbBuffers = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Long> dirtyUploadQueue = new ConcurrentLinkedQueue<>();

    public void onFrameTick(double deltaTicks) {
        this.centerX += this.velocityX * deltaTicks;
        this.centerZ += this.velocityZ * deltaTicks;
        this.velocityX *= Math.pow(FRICTION, deltaTicks);
        this.velocityZ *= Math.pow(FRICTION, deltaTicks);
        if (Math.abs(this.velocityX) < 0.005) this.velocityX = 0.0;
        if (Math.abs(this.velocityZ) < 0.005) this.velocityZ = 0.0;
        this.zoom += (this.targetZoom - this.zoom) * Math.min(1.0, ZOOM_LERP * deltaTicks);
    }

    public void dragByScreenPixels(double dxPx, double dyPx) {
        double worldDx = -dxPx / Math.max(0.15, this.zoom);
        double worldDz = -dyPx / Math.max(0.15, this.zoom);
        this.centerX += worldDx;
        this.centerZ += worldDz;
        this.velocityX = 0.45 * this.velocityX + 0.55 * worldDx;
        this.velocityZ = 0.45 * this.velocityZ + 0.55 * worldDz;
    }

    public void zoomAtCursor(double cursorOffsetX, double cursorOffsetY, double scrollDelta) {
        double prevZoom = this.targetZoom;
        double nextZoom = Math.clamp(prevZoom * Math.pow(1.18, scrollDelta), 0.25, 16.0);
        double worldBeforeX = this.centerX + cursorOffsetX / prevZoom;
        double worldBeforeZ = this.centerZ + cursorOffsetY / prevZoom;
        this.targetZoom = nextZoom;
        this.centerX = worldBeforeX - cursorOffsetX / nextZoom;
        this.centerZ = worldBeforeZ - cursorOffsetY / nextZoom;
    }

    public void switchDimension(String dimensionId) {
        if (!this.activeDimension.equals(dimensionId)) {
            this.activeDimension = dimensionId;
            this.velocityX = 0.0;
            this.velocityZ = 0.0;
        }
    }

    /**
     * Called strictly from background worker thread (never GUI render thread!) when new Quart/Terrain
     * evidence arrives for chunk (chunkX, chunkZ), staging a 16x16 ARGB pixel patch into the tile buffer.
     */
    public void stageQuartTilePatchOffThread(int chunkX, int chunkZ, int[] argb4x4Quarts) {
        if (argb4x4Quarts == null || argb4x4Quarts.length != 16) return;
        int tileX = Math.floorDiv(chunkX, TILE_CHUNKS);
        int tileZ = Math.floorDiv(chunkZ, TILE_CHUNKS);
        long tileKey = (((long) tileX) << 32) | (tileZ & 0xFFFF_FFFFL);

        int[] buffer = dirtyTileArgbBuffers.computeIfAbsent(tileKey, ignored -> new int[64 * 64]);
        int localCx = Math.floorMod(chunkX, TILE_CHUNKS);
        int localCz = Math.floorMod(chunkZ, TILE_CHUNKS);
        for (int qz = 0; qz < 4; qz++) {
            int rowBase = (localCz * 4 + qz) * 64 + (localCx * 4);
            System.arraycopy(argb4x4Quarts, qz * 4, buffer, rowBase, 4);
        }
        dirtyUploadQueue.offer(tileKey);
    }

    /**
     * Drains up to {@code maxUploadsPerFrame} dirty tiles on the Blaze3D render thread for GPU upload.
     */
    public Long pollNextDirtyTileForGpuUpload() {
        return dirtyUploadQueue.poll();
    }

    public int[] getTileArgbSnapshot(long tileKey) {
        return dirtyTileArgbBuffers.get(tileKey);
    }

    public double centerX() { return centerX; }
    public double centerZ() { return centerZ; }
    public double zoom() { return zoom; }
    public String activeDimension() { return activeDimension; }
}
