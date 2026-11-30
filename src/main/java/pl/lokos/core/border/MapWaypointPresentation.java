package pl.lokos.core.border;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** Only the pin uses the pack font; text and distance always use Minecraft's ordinary font. */
public final class MapWaypointPresentation {
    private static final Key TEXT_FONT=Key.key("minecraft","default"),MAP_FONT=Key.key("core","map_symbols");
    private static final TextColor GOLD=TextColor.color(0xFFE47A),MINT=TextColor.color(0x89E5B0),MUTED=TextColor.color(0xA8B7C9);
    private MapWaypointPresentation(){}
    public static Component waiting(int x,int z){
        return Component.text("Cel Survival • sektor "+WorldMapBounds.label(x,z),GOLD)
                .append(Component.text(" • wejdź przez /rtp, aby rozpocząć prowadzenie",MINT)).font(TEXT_FONT);
    }
    public static Component label(boolean pack,boolean pinned,int x,int z,long distance,String cardinal){
        return label(pack,pinned,x,z,distance,cardinal,null);
    }
    /**
     * Floating card: pin + title, sector, then the turn arrow (relative to where the player looks) and distance.
     * The trailing space after the pin stays in the default font: the pack font has no space glyph.
     */
    public static Component label(boolean pack,boolean pinned,int x,int z,long distance,String cardinal,String arrow){
        Component pin=pack?Component.text(Character.toString(0xEAF1),NamedTextColor.WHITE).font(MAP_FONT)
                :Component.empty();
        Component text=Component.text((pack?" ":"")+(pinned?"CEL WYPRAWY":"PODGLĄD SEKTORA"),GOLD).decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text("sektor "+WorldMapBounds.label(x,z),MUTED).decoration(TextDecoration.BOLD,false))
                .append(Component.newline())
                .append(Component.text((arrow==null?"":arrow+" "),MINT).decoration(TextDecoration.BOLD,true))
                .append(Component.text(distance(distance)+" bloków",NamedTextColor.WHITE).decoration(TextDecoration.BOLD,false))
                .append(Component.text(" • "+cardinal,MUTED).decoration(TextDecoration.BOLD,false));
        return Component.empty().append(pin).append(text.font(TEXT_FONT)).decoration(TextDecoration.ITALIC,false);
    }
    /** The fixed marker standing over the target: pin, title, sector and the straight-line distance. */
    public static Component anchor(boolean pack,int x,int z,long distance){
        Component pin=pack?Component.text(Character.toString(0xEAF1),NamedTextColor.WHITE).font(MAP_FONT):Component.empty();
        Component text=Component.text((pack?" ":"")+"TWÓJ CEL",GOLD).decorate(TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text("Sektor "+WorldMapBounds.label(x,z),NamedTextColor.WHITE).decoration(TextDecoration.BOLD,false))
                .append(Component.newline())
                .append(Component.text(distance(distance)+" bloków stąd",MUTED).decoration(TextDecoration.BOLD,false));
        return Component.empty().append(pin).append(text.font(TEXT_FONT)).decoration(TextDecoration.ITALIC,false);
    }
    /** Actionbar row while the found sector is being explored; legacy colours for the status bar. */
    public static String explore(int x,int z,int percent,int requiredPercent,double share,boolean inside){
        int filled=(int)Math.round(Math.clamp(share,0,1)*20);
        String bar="&#89E5B0"+"|".repeat(filled)+"&#4A5563"+"|".repeat(20-filled);
        if(!inside)return "&#FFE47AWróć do sektora "+WorldMapBounds.label(x,z)+" &#687A8C• "+bar+" &#FAFAF7"+percent+"% &#687A8C/ &#FFE47A"+requiredPercent+"%";
        return "&#89E5B0Zbadaj "+requiredPercent+"% sektora "+WorldMapBounds.label(x,z)+" &#687A8C• "+bar+" &#FAFAF7"+percent+"% &#687A8C/ &#FFE47A"+requiredPercent+"%";
    }
    /** Brief row when entering an undiscovered sector and on every +10%. */
    public static String sectorHint(int x,int z,int percent,int requiredPercent,double share){
        int filled=(int)Math.round(Math.clamp(share,0,1)*20);
        return "&#BBC8D7Nieodkryty sektor "+WorldMapBounds.label(x,z)+" &#687A8C• &#89E5B0"+"|".repeat(filled)+"&#4A5563"+"|".repeat(20-filled)
                +" &#FAFAF7"+percent+"% &#687A8C/ &#FFE47A"+requiredPercent+"%";
    }
    public static Component heading(int x,int z,long distance,MapWaypointProjection.Bearing bearing,boolean inside){
        if(inside)return Component.text("Sektor odnaleziony • "+WorldMapBounds.label(x,z)+" • /mapa stop",MINT).font(TEXT_FONT);
        return Component.text(bearing.arrow()+" ",MINT).append(Component.text("Sektor "+WorldMapBounds.label(x,z),GOLD))
                .append(Component.text(" • "+distance(distance)+" bloków • "+bearing.cardinal(),NamedTextColor.WHITE)).font(TEXT_FONT);
    }
    public static String distance(long blocks){return String.format(java.util.Locale.ROOT,"%,d",Math.max(0,blocks)).replace(',',' ');}
}
