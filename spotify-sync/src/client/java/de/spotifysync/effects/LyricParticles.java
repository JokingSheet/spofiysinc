package de.spotifysync.effects;

import de.spotifysync.config.ModConfig;
import de.spotifysync.audio.AudioFeatures;
import de.spotifysync.music.LyricLine;
import de.spotifysync.music.MusicState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Lyrics als Partikel: Jedes Wort wird per Java2D in eine Punktwolke gerastert und als
 * Staub-Partikel in die Welt gezeichnet. Die Woerter drehen sich zum Spieler, schweben,
 * wachsen, pulsieren im Beat und loesen sich auf. Im Aura-Modus kreisen sie um den Spieler.
 * Steht Java2D nicht zur Verfuegung (z. B. keine Schriften), wird das Feature automatisch
 * deaktiviert; das HUD zeigt die aktuelle Zeile dann weiterhin als Text.
 */
public final class LyricParticles {
    private static final Logger LOGGER = LoggerFactory.getLogger("spotifysync");

    static {
        try { System.setProperty("java.awt.headless", "true"); } catch (Throwable ignored) { }
    }

    private record Glyph(float[] px, float[] py, float width) {}

    private static final class Sprite {
        Glyph glyph;
        double x, y, z, vx, vy, vz;
        int age, life, color;
        float scale;
        double angle, radius, yOff;
        boolean aura;
    }

    private final MusicState state;
    private final ModConfig cfg;
    private final Random rnd = new Random();
    private final List<Sprite> sprites = new ArrayList<>();
    private final Map<String, Glyph> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Glyph> e) { return size() > 300; }
    };
    private boolean glyphsAvailable = true;
    private List<LyricLine> lastLyrics = List.of();
    private int lastIdx = -1;

    public LyricParticles(MusicState state, ModConfig cfg) {
        this.state = state;
        this.cfg = cfg;
    }

    public boolean available() { return glyphsAvailable; }

    public void clear() { sprites.clear(); }

    /** Aktuelle Zeile fuer das HUD (auch ohne Partikel nutzbar). */
    public String currentLine() {
        List<LyricLine> lines = state.lyrics;
        if (lines.isEmpty()) return null;
        int idx = indexAt(lines, state.positionMs());
        return idx < 0 ? null : lines.get(idx).text();
    }

    public void tick(Minecraft mc, AudioFeatures f, float budget, float beatEnv, Preset preset) {
        List<LyricLine> lines = state.lyrics;
        if (lines != lastLyrics) {
            lastLyrics = lines;
            lastIdx = -1;
            sprites.clear();
        }
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null) return;
        if (!glyphsAvailable) return;

        if (!lines.isEmpty() && state.playing) {
            long pos = state.positionMs();
            int idx = indexAt(lines, pos);
            if (idx != lastIdx) {
                if (idx > lastIdx && idx >= 0 && pos - lines.get(idx).timeMs() < 1500) {
                    spawnLine(lines.get(idx).text(), player, f, preset);
                }
                lastIdx = idx;
            }
        }

        Iterator<Sprite> it = sprites.iterator();
        while (it.hasNext()) {
            Sprite s = it.next();
            s.age++;
            if (s.age >= s.life) { it.remove(); continue; }
            if (s.aura) {
                s.angle += 0.035 * cfg.lyricSpeed * (1.0 + f.level());
                s.x = player.getX() + Math.cos(s.angle) * s.radius;
                s.z = player.getZ() + Math.sin(s.angle) * s.radius;
                s.y = player.getY() + s.yOff + Math.sin(s.age * 0.05) * 0.15;
            } else {
                s.x += s.vx * cfg.lyricSpeed;
                s.y += s.vy * cfg.lyricSpeed;
                s.z += s.vz * cfg.lyricSpeed;
            }
            emit(level, player, s, budget, beatEnv);
        }
    }

    private void emit(ClientLevel level, LocalPlayer player, Sprite s, float budget, float beatEnv) {
        float progress = (float) s.age / s.life;
        float fadeIn = Math.min(1f, s.age / 10f);
        float fadeOut = Math.min(1f, (s.life - s.age) / 20f);
        float prob = fadeIn * fadeOut * 0.45f * Math.min(1.5f, budget);
        float size = s.scale * (0.7f + 0.6f * progress) * (1f + 0.25f * beatEnv);

        // Blickrichtung vom Spieler zum Wort -> "rechts" fuer lesbaren Text
        double dx = s.x - player.getX();
        double dz = s.z - player.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-4) return;
        double fx = dx / len, fz = dz / len;
        double rx = -fz, rz = fx;

        float dustSize = 0.75f + 0.3f * beatEnv;
        Glyph g = s.glyph;
        for (int i = 0; i < g.px.length; i++) {
            if (!Fx.canSpawn()) return;
            if (rnd.nextFloat() > prob) continue;
            double ox = g.px[i] * size;
            double oy = g.py[i] * size;
            Fx.spawn(level, Fx.dust(s.color, dustSize), s.x + rx * ox, s.y + oy, s.z + rz * ox, 0, 0, 0);
        }
    }

    private void spawnLine(String text, LocalPlayer player, AudioFeatures f, Preset preset) {
        String[] words = text.trim().split("\\s+");
        List<String> chosen = new ArrayList<>();
        for (String w : words) {
            String clean = w.replaceAll("[^\\p{L}\\p{N}'!?]", "");
            if (!clean.isEmpty()) chosen.add(clean);
        }
        // Bei langen Zeilen die laengsten Woerter bevorzugen
        int max = Math.max(1, Math.min(cfg.lyricCount, 6));
        if (chosen.size() > max) {
            List<String> sorted = new ArrayList<>(chosen);
            sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
            List<String> keep = new ArrayList<>(sorted.subList(0, max));
            List<String> ordered = new ArrayList<>();
            for (String w : chosen) if (keep.remove(w)) ordered.add(w);
            chosen = ordered;
        }

        double yaw = Math.toRadians(player.getYRot());
        // MC: yaw 0 = +Z, Blickvektor = (-sin, cos)
        double baseDirX = -Math.sin(yaw), baseDirZ = Math.cos(yaw);
        double baseAngle = Math.atan2(baseDirZ, baseDirX);

        for (int i = 0; i < chosen.size(); i++) {
            Glyph g = glyph(chosen.get(i));
            if (g == null) return;
            Sprite s = new Sprite();
            s.glyph = g;
            s.color = Fx.pickColor(cfg, preset);
            s.life = (int) ((90 + rnd.nextInt(60)) / Math.max(0.5, cfg.lyricSpeed * 0.7 + 0.3));
            s.scale = (float) (1.1 + rnd.nextDouble() * 0.7) * (0.8f + 0.5f * f.level());
            s.aura = cfg.auraMode;
            if (s.aura) {
                s.angle = baseAngle + (Math.PI * 2.0 * i / Math.max(1, chosen.size())) + rnd.nextDouble() * 0.3;
                s.radius = 2.6 + rnd.nextDouble() * 1.2;
                s.yOff = 0.2 + rnd.nextDouble() * 1.8;
            } else {
                double a = baseAngle + (rnd.nextDouble() - 0.5) * Math.toRadians(130);
                double dist = cfg.lyricDistance * (0.6 + rnd.nextDouble() * 0.5);
                s.x = player.getX() + Math.cos(a) * dist;
                s.z = player.getZ() + Math.sin(a) * dist;
                s.y = player.getEyeY() + (rnd.nextDouble() - 0.35) * 2.5;
                s.vx = (rnd.nextDouble() - 0.5) * 0.03;
                s.vz = (rnd.nextDouble() - 0.5) * 0.03;
                s.vy = 0.008 + rnd.nextDouble() * 0.02;
            }
            sprites.add(s);
        }
        while (sprites.size() > Math.max(1, cfg.lyricCount)) sprites.remove(0);
    }

    private static int indexAt(List<LyricLine> lines, long pos) {
        int lo = 0, hi = lines.size() - 1, res = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs() <= pos) { res = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return res;
    }

    private Glyph glyph(String word) {
        Glyph g = cache.get(word);
        if (g != null) return g;
        try {
            g = rasterize(word);
            cache.put(word, g);
            return g;
        } catch (Throwable t) {
            glyphsAvailable = false;
            LOGGER.warn("Lyrics-Partikel deaktiviert (Java2D/Schriften nicht verfuegbar): {}", t.toString());
            return null;
        }
    }

    private Glyph rasterize(String word) {
        Font font = new Font(Font.SANS_SERIF, Font.BOLD, 44);
        BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D pg = probe.createGraphics();
        FontMetrics fm = pg.getFontMetrics(font);
        int w = Math.max(4, fm.stringWidth(word) + 6);
        int h = fm.getHeight();
        int ascent = fm.getAscent();
        pg.dispose();

        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setFont(font);
        g2.setColor(Color.WHITE);
        g2.drawString(word, 3, ascent);
        g2.dispose();

        List<float[]> pts = new ArrayList<>();
        int step = 3;
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                if (((img.getRGB(x, y) >>> 24) & 0xFF) > 128) {
                    pts.add(new float[]{(x - w / 2f) / h, (h / 2f - y) / h});
                }
            }
        }
        Collections.shuffle(pts, rnd);
        int n = Math.min(pts.size(), 220);
        float[] px = new float[n], py = new float[n];
        for (int i = 0; i < n; i++) { px[i] = pts.get(i)[0]; py[i] = pts.get(i)[1]; }
        return new Glyph(px, py, (float) w / h);
    }
}
