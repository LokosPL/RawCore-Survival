package pl.lokos.core.performance;

/**
 * Pure virtual model. Never changes real ticks, CPU load, RAM pressure, world
 * settings or admission gates. Each sample represents ten virtual seconds.
 */
public final class GovernorSimulationScenario {
    public static final int DURATION_SECONDS = 120;
    public static final int SAMPLE_SECONDS = 10;
    public static final int SAMPLE_COUNT = DURATION_SECONDS / SAMPLE_SECONDS;

    public record Step(int elapsedSeconds, double simulatedTps, int simulatedTier,
                       int simulatedAdmissionLimit) {}

    private int tier;
    private int bad;
    private int good;

    public Step step(int index, int baseLimit, int onlinePlayers) {
        if (index < 0 || index >= SAMPLE_COUNT)
            throw new IllegalArgumentException("Niepoprawny etap symulacji.");
        double tps = index < 3 ? 16.5 : index < 6 ? 14.0 : 19.8;
        if (RuntimeGovernorPolicy.overloaded(tps, 65)) {
            bad++;
            good = 0;
        } else if (RuntimeGovernorPolicy.recovered(tps, 65)) {
            good++;
            bad = 0;
        } else {
            bad = 0;
            good = 0;
        }
        tier = RuntimeGovernorPolicy.nextTier(tier, bad, good, true);
        if (bad >= 3 || good >= 6) {
            bad = 0;
            good = 0;
        }
        return new Step((index + 1) * SAMPLE_SECONDS, tps, tier,
                RuntimeGovernorPolicy.protectedAdmissionLimit(baseLimit, tier, onlinePlayers));
    }
}
