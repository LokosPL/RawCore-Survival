package pl.lokos.core.rtp;
import org.bukkit.Material;
/** New signed note blocks; legacy signed barrels and enchanting tables remain usable. */
public final class RtpPadMaterial {
    private RtpPadMaterial(){}
    public static final Material CURRENT=Material.NOTE_BLOCK;
    public static boolean accepts(Material material){return material==CURRENT||material==Material.BARREL||material==Material.ENCHANTING_TABLE;}
}
