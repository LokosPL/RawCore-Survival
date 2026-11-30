package pl.lokos.core.border;

/** Horizontal bearing to a real, border-clipped sector; no terrain reads or pathfinding. */
public final class CartographerNavigation {
    private CartographerNavigation() {}
    public record Guide(double x, double z, long distance, String direction, boolean inside) {}

    public static Guide guide(double x, double z, WorldMapBounds.Sector bounds) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || bounds == null || bounds.empty())
            throw new IllegalArgumentException("Nieprawidłowy cel mapy");
        boolean inside = x >= bounds.minX() && x < bounds.maxX() + 1.0
                && z >= bounds.minZ() && z < bounds.maxZ() + 1.0;
        if (inside) return new Guide(x, z, 0, "jesteś w sektorze", true);
        double targetX = Math.clamp(x, bounds.minX() + 0.5, bounds.maxX() + 0.5);
        double targetZ = Math.clamp(z, bounds.minZ() + 0.5, bounds.maxZ() + 0.5);
        double dx = targetX - x, dz = targetZ - z;
        double bearing = (Math.toDegrees(Math.atan2(dx, -dz)) + 360.0) % 360.0;
        String direction = switch ((int) Math.floor((bearing + 22.5) / 45.0) % 8) {
            case 0 -> "N • północ";
            case 1 -> "NE • północny wschód";
            case 2 -> "E • wschód";
            case 3 -> "SE • południowy wschód";
            case 4 -> "S • południe";
            case 5 -> "SW • południowy zachód";
            case 6 -> "W • zachód";
            default -> "NW • północny zachód";
        };
        return new Guide(targetX, targetZ, (long) Math.ceil(Math.hypot(dx, dz)), direction, false);
    }
}
