package pl.lokos.core.race;

/** Pure rules of the Ghast time trial ("Wyścig Ghastów"). */
public final class RaceRules {
    private RaceRules() {}

    /** A gate is passed when the rider is this close (blocks, 3D) to its centre. */
    public static final double GATE_RADIUS = 7.0;
    /** Maximum time between two gates; slower runs are cancelled. */
    public static final long LEG_TIMEOUT_MS = 120_000L;
    public static final int MIN_GATES = 3;
    public static final int MAX_GATES = 24;
    public static final int MAX_TRACKS = 8;
    public static final int TOP = 10;

    public static boolean inGate(double px, double py, double pz, double gx, double gy, double gz) {
        double dx = px - gx, dy = py - gy, dz = pz - gz;
        return dx * dx + dy * dy + dz * dz <= GATE_RADIUS * GATE_RADIUS;
    }

    public static boolean validName(String name) {
        return name != null && name.matches("[a-z0-9_-]{2,16}");
    }

    /** 83456 ms -> "01:23.4". */
    public static String format(long millis) {
        long clamped = Math.max(0, millis);
        long minutes = clamped / 60_000;
        long seconds = (clamped / 1000) % 60;
        long tenths = (clamped % 1000) / 100;
        return String.format("%02d:%02d.%d", minutes, seconds, tenths);
    }
}
