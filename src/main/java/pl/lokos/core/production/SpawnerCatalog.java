package pl.lokos.core.production;

import org.bukkit.entity.EntityType;

public enum SpawnerCatalog {
    CHICKEN("Kurczak", 2000, 45), PIG("Świnia", 2500, 45), RABBIT("Królik", 3000, 45),
    SHEEP("Owca", 3500, 50), COW("Krowa", 4500, 50), ZOMBIE("Zombie", 5500, 50),
    SPIDER("Pająk", 6000, 55), SKELETON("Szkielet", 7500, 55), CREEPER("Creeper", 9000, 60),
    SLIME("Slime", 11000, 70), BLAZE("Blaze", 14000, 75), ENDERMAN("Enderman", 18000, 90);

    public final String label;
    public final int dollars, seconds;
    SpawnerCatalog(String label, int dollars, int seconds) {
        this.label = label;
        this.dollars = dollars;
        this.seconds = seconds;
    }
    public static final int MAX_LEVEL=5;
    private static final int[] FROM={1,1,2,2,3},TO={4,4,4,5,5},PRICE={0,50,90,140,200};
    /** Every level shortens the wait by 6%, never below half of the catalogue time. */
    public static int interval(int seconds,int level){return Math.max(seconds/2,Math.round(seconds*(100-6*(level-1))/100f));}
    public static int fewest(int level){return FROM[level-1];}
    public static int most(int level){return TO[level-1];}
    /** Price of reaching {@code level}, a share of the spawner's own price. */
    public static long upgradeCents(int spawnerDollars,int level){return spawnerDollars*(long)PRICE[level-1];}
    public EntityType type() { return EntityType.valueOf(name()); }
}
