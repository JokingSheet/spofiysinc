package de.spotifysync.effects;

import de.spotifysync.config.ModConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;

import java.awt.Color;
import java.util.concurrent.ThreadLocalRandom;

/** Hilfsfunktionen: Farben, Partikel-Spawning mit hartem Limit pro Tick. */
public final class Fx {
    private static int spawned;
    private static int cap = 400;

    private Fx() {}

    public static void beginTick(float budget) {
        spawned = 0;
        cap = (int) (450 * budget) + 60;
    }

    public static boolean canSpawn() { return spawned < cap; }

    public static void spawn(ClientLevel level, ParticleOptions p, double x, double y, double z, double vx, double vy, double vz) {
        if (spawned >= cap) return;
        spawned++;
        level.addParticle(p, x, y, z, vx, vy, vz);
    }

    public static DustParticleOptions dust(int rgb, float size) {
        return new DustParticleOptions(rgb & 0xFFFFFF, size);
    }

    /** Gesamtfaktor fuer Partikelmengen (Dichte-Regler x Preset x FPS-Modus). */
    public static float budget(ModConfig cfg, Preset preset) {
        return Math.max(0.05f, cfg.particleDensity * preset.density * Perf.fpsFactor(cfg));
    }

    public static int pickColor(ModConfig cfg, Preset preset) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        switch (cfg.colorMode) {
            case "RAINBOW": return Color.HSBtoRGB((System.currentTimeMillis() % 6000) / 6000f + r.nextFloat() * 0.1f, 0.85f, 1f) & 0xFFFFFF;
            case "CYAN": return 0x00E5FF;
            case "MAGENTA": return 0xFF2BD6;
            case "GOLD": return 0xFFC933;
            case "GREEN": return 0x3DFF7A;
            default: return preset.palette[r.nextInt(preset.palette.length)];
        }
    }
}
