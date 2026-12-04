package de.spotifysync.effects;

import de.spotifysync.RuntimeFlags;
import de.spotifysync.audio.AudioAnalyzer;
import de.spotifysync.audio.AudioFeatures;
import de.spotifysync.camera.CinematicCamera;
import de.spotifysync.config.ModConfig;
import de.spotifysync.music.MusicState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.ParticleTypes;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * Setzt Audio-Ereignisse (Beat, Chorus, Drop) in Partikel, Schockwellen, Blitze und Kamera-Impulse um.
 * Laeuft komplett im Client-Tick (20 Hz). Die Partikelmenge ist durch Dichte, Preset und FPS-Modus begrenzt.
 */
public final class EffectManager {
    private static final class Wave {
        double x, y, z, r;
        int delay, age, maxAge = 28, color;
        double speed;
    }

    private final MusicState state;
    private final AudioAnalyzer audio;
    private final ModConfig cfg;
    private final LyricParticles lyricFx;
    private final Random rnd = new Random();
    private final List<Wave> waves = new ArrayList<>();

    private long lastBeatId, lastClimaxId;
    private int lastChorusIdx = -1;
    private long[] lastChorusArray;
    private long tickCount, lastClimaxTick = -1000;
    private float beatEnv;
    private float flash;

    public EffectManager(MusicState state, AudioAnalyzer audio, ModConfig cfg) {
        this.state = state;
        this.audio = audio;
        this.cfg = cfg;
        this.lyricFx = new LyricParticles(state, cfg);
    }

    public LyricParticles lyrics() { return lyricFx; }

    public Preset preset() { return Preset.byName(cfg.preset); }

    /** Aktuelle Blitz-Staerke 0..1 fuer das HUD; wird dort pro Frame abgebaut. */
    public float consumeFlash(float decay) {
        float f = flash;
        flash = Math.max(0f, flash - decay);
        return f;
    }

    public void tick(Minecraft mc) {
        tickCount++;
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null) return;
        if (RuntimeFlags.effectsDisabled) { waves.clear(); lyricFx.clear(); flash = 0; return; }
        if (mc.isPaused()) return;

        Preset preset = preset();
        float budget = Fx.budget(cfg, preset);
        Fx.beginTick(budget);
        AudioFeatures f = audio.features();
        beatEnv *= 0.82f;

        CinematicCamera.INSTANCE.setMusic(f.intensity(), preset);
        updateWaves(level);

        if (!state.playing) return;

        // Ruhige Grundstimmung: sanft schwebende Partikel, mehr bei hoher Intensitaet
        spawnAmbient(level, player, f, preset, budget);

        // Beats
        if (cfg.beatDetectionEnabled && f.beatId() != lastBeatId) {
            lastBeatId = f.beatId();
            onBeat(level, player, f.beatStrength(), preset, budget);
        }

        // Chorus (aus Lyrics-Struktur) und Drops (aus Audio-Intensitaet)
        boolean climax = false;
        long[] starts = state.chorusStarts;
        if (starts != lastChorusArray) { lastChorusArray = starts; lastChorusIdx = -1; }
        if (starts.length > 0) {
            long pos = state.positionMs();
            int idx = -1;
            for (int i = 0; i < starts.length; i++) if (starts[i] <= pos) idx = i;
            if (idx != lastChorusIdx) {
                if (idx >= 0 && pos - starts[idx] < 1500) climax = true;
                lastChorusIdx = idx;
            }
        }
        if (cfg.beatDetectionEnabled && f.climaxId() != lastClimaxId) {
            lastClimaxId = f.climaxId();
            if (tickCount - lastClimaxTick > 100) climax = true;
        }
        if (climax) triggerClimax(level, player, 1.0f, preset, budget);

        if (cfg.lyricsEnabled) lyricFx.tick(mc, f, budget, beatEnv, preset);
    }

    /** Fuer den Test-Button im Menue. */
    public void triggerTest(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;
        Preset p = preset();
        float budget = Fx.budget(cfg, p);
        Fx.beginTick(budget);
        triggerClimax(mc.level, mc.player, 1.0f, p, budget);
    }

    private void spawnAmbient(ClientLevel level, LocalPlayer player, AudioFeatures f, Preset preset, float budget) {
        int count = (int) Math.round((1 + f.intensity() * 6) * budget * cfg.effectIntensity);
        for (int i = 0; i < count; i++) {
            double a = rnd.nextDouble() * Math.PI * 2;
            double d = 2.5 + rnd.nextDouble() * 7;
            double x = player.getX() + Math.cos(a) * d;
            double z = player.getZ() + Math.sin(a) * d;
            double y = player.getY() + rnd.nextDouble() * 4 - 0.3;
            if (rnd.nextInt(3) == 0) {
                Fx.spawn(level, ParticleTypes.END_ROD, x, y, z, 0, 0.01 + rnd.nextDouble() * 0.02, 0);
            } else {
                Fx.spawn(level, Fx.dust(Fx.pickColor(cfg, preset), 1.0f), x, y, z, 0, 0.02, 0);
            }
        }
    }

    private void onBeat(ClientLevel level, LocalPlayer player, float strength, Preset preset, float budget) {
        beatEnv = Math.max(beatEnv, strength);
        CinematicCamera.INSTANCE.onBeat(strength);
        double power = cfg.effectIntensity * preset.intensity;
        int n = (int) Math.round((16 + 20 * strength) * budget * power);
        ring(level, player.getX(), player.getY() + 0.15, player.getZ(), 1.4 + 1.2 * strength, n, Fx.pickColor(cfg, preset), 0.0);
        if (strength > 0.8f) {
            Wave w = new Wave();
            w.x = player.getX(); w.y = player.getY() + 0.15; w.z = player.getZ();
            w.r = 1.0; w.speed = 0.35; w.maxAge = 14; w.color = Fx.pickColor(cfg, preset);
            waves.add(w);
            int sparks = (int) Math.round(10 * budget * power);
            for (int i = 0; i < sparks; i++) {
                double a = rnd.nextDouble() * Math.PI * 2;
                Fx.spawn(level, ParticleTypes.END_ROD, player.getX(), player.getY() + 0.5, player.getZ(),
                        Math.cos(a) * 0.15, 0.1 + rnd.nextDouble() * 0.15, Math.sin(a) * 0.15);
            }
        }
    }

    private void triggerClimax(ClientLevel level, LocalPlayer player, float power, Preset preset, float budget) {
        lastClimaxTick = tickCount;
        float p = power * cfg.effectIntensity * preset.intensity;
        CinematicCamera.INSTANCE.kick(p);
        CinematicCamera.INSTANCE.onClimax();
        if (!cfg.explosionsEnabled) return;

        if (cfg.screenFlash) flash = Math.min(0.35f, 0.25f * p);

        // Drei gestaffelte Schockwellen
        for (int i = 0; i < 3; i++) {
            Wave w = new Wave();
            w.x = player.getX(); w.y = player.getY() + 0.2; w.z = player.getZ();
            w.r = 0.8; w.speed = 0.6 + 0.1 * i; w.delay = i * 4; w.maxAge = 30;
            w.color = Fx.pickColor(cfg, preset);
            waves.add(w);
        }
        // Kugelfoermige Explosion
        int burst = (int) Math.round(140 * budget * p);
        for (int i = 0; i < burst; i++) {
            double theta = rnd.nextDouble() * Math.PI * 2;
            double phi = Math.acos(2 * rnd.nextDouble() - 1);
            double sp = 0.3 + rnd.nextDouble() * 0.7;
            double vx = Math.sin(phi) * Math.cos(theta) * sp;
            double vy = Math.cos(phi) * sp;
            double vz = Math.sin(phi) * Math.sin(theta) * sp;
            if (i % 2 == 0) Fx.spawn(level, ParticleTypes.END_ROD, player.getX(), player.getY() + 1.0, player.getZ(), vx, vy, vz);
            else Fx.spawn(level, Fx.dust(Fx.pickColor(cfg, preset), 1.5f), player.getX(), player.getY() + 1.0, player.getZ(), vx * 0.5, vy * 0.5, vz * 0.5);
        }
        // Energiesaeule
        int beam = (int) Math.round(40 * budget * p);
        for (int i = 0; i < beam; i++) {
            Fx.spawn(level, ParticleTypes.FIREWORK, player.getX() + (rnd.nextDouble() - 0.5) * 0.6, player.getY() + rnd.nextDouble() * 2,
                    player.getZ() + (rnd.nextDouble() - 0.5) * 0.6, 0, 0.3 + rnd.nextDouble() * 0.4, 0);
        }
    }

    private void updateWaves(ClientLevel level) {
        Iterator<Wave> it = waves.iterator();
        while (it.hasNext()) {
            Wave w = it.next();
            if (w.delay > 0) { w.delay--; continue; }
            w.age++;
            w.r += w.speed;
            if (w.age >= w.maxAge) { it.remove(); continue; }
            float fade = 1f - (float) w.age / w.maxAge;
            int n = (int) Math.max(12, (24 + w.r * 6) * Fx.budget(cfg, preset()) * fade);
            ring(level, w.x, w.y, w.z, w.r, n, w.color, 0.02);
        }
    }

    private void ring(ClientLevel level, double cx, double cy, double cz, double r, int n, int color, double vy) {
        double phase = rnd.nextDouble() * Math.PI * 2;
        for (int i = 0; i < n; i++) {
            if (!Fx.canSpawn()) return;
            double a = phase + Math.PI * 2 * i / n;
            Fx.spawn(level, Fx.dust(color, 1.2f), cx + Math.cos(a) * r, cy, cz + Math.sin(a) * r, 0, vy, 0);
        }
    }
}
