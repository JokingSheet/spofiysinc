package de.spotifysync.audio;

/**
 * Unveraenderlicher Schnappschuss der Audioanalyse. Der Analyse-Thread veroeffentlicht ihn
 * ueber ein volatile-Feld, der Client-Thread liest ihn (keine Locks, keine Allokation pro Frame).
 * Alle Pegel sind auf 0..1 normalisiert.
 */
public record AudioFeatures(long beatId, float beatStrength, float bass, float mid, float high,
                            float level, float intensity, boolean calm, long climaxId, boolean live) {
    public static final AudioFeatures IDLE = new AudioFeatures(0, 0, 0, 0, 0, 0, 0, true, 0, false);
}
