package pl.lokos.core.build;

import org.bukkit.Material;
import java.util.*;
import java.util.regex.Pattern;

/** Strict validation, XYZ volume and deterministic weighted block choices. */
public final class BuildPolicy {
    private BuildPolicy(){}
    /** Small synchronous replace/brush operations retain their original safe cap. */
    public static final int MAX_BLOCKS=8192;
    /** Upper bound for incremental .schem import/export and undo. */
    public static final int MAX_SCHEMATIC_BLOCKS=SpongeSchematicCodec.MAX_BLOCKS;
    public static final int MAX_BRUSH_RADIUS=5;
    private static final Pattern NAME=Pattern.compile("[a-z0-9_-]{1,32}");
    public record Box(int minX,int minY,int minZ,int maxX,int maxY,int maxZ){
        public int width(){return maxX-minX+1;}
        public int height(){return maxY-minY+1;}
        public int depth(){return maxZ-minZ+1;}
        public int size(){return width()*height()*depth();}
    }
    public static Box box(int ax,int ay,int az,int bx,int by,int bz){
        return box(ax,ay,az,bx,by,bz,MAX_BLOCKS);
    }
    public static Box box(int ax,int ay,int az,int bx,int by,int bz,int limit){
        if(limit<1||limit>MAX_SCHEMATIC_BLOCKS)
            throw new IllegalArgumentException("Nieprawidłowy limit budowania.");
        long x=Math.abs((long)ax-bx)+1L;
        long y=Math.abs((long)ay-by)+1L;
        long z=Math.abs((long)az-bz)+1L;
        if(x>limit||y>limit||z>limit||x*y>limit||x*y*z>limit)
            throw new IllegalArgumentException(
                    "Obszar przekracza limit "+limit+" bloków.");
        return new Box(Math.min(ax,bx),Math.min(ay,by),Math.min(az,bz),
                Math.max(ax,bx),Math.max(ay,by),Math.max(az,bz));
    }
    public static String name(String name){
        String normalized=name==null?"":name.toLowerCase(Locale.ROOT);
        if(!NAME.matcher(normalized).matches())
            throw new IllegalArgumentException("Nazwa schematu: 1–32 litery a-z, cyfry, _ lub -.");
        return normalized;
    }
    public static Material block(String raw){
        if(raw==null)throw new IllegalArgumentException("Podaj blok.");
        String input=raw.strip().toUpperCase(Locale.ROOT).replace(' ','_');
        input=switch(input){
            case "0","POWIETRZE" -> "AIR";
            case "TRAWA","TRAWA_BLOK","BLOK_TRAWY" -> "GRASS_BLOCK";
            case "ZWIR","ŻWIR" -> "GRAVEL";
            case "GLINA" -> "CLAY";
            case "PIASEK" -> "SAND";
            default -> input;
        };
        Material material=Material.matchMaterial(input);
        if(material==null||!material.isBlock()||material==Material.VOID_AIR
                ||material==Material.CAVE_AIR)
            throw new IllegalArgumentException("Nieznany blok: "+raw);
        return material;
    }
    public record Weighted(Material material,int weight){}
    /** Accept 20%trawa,20%zwir,20%glina,40%piasek or GRASS_BLOCK:20,... */
    public static List<Weighted> mix(String raw){
        if(raw==null||raw.length()>400)throw new IllegalArgumentException("Zbyt długi wzór mieszania.");
        String[] entries=raw.split(",");
        if(entries.length<2||entries.length>8)
            throw new IllegalArgumentException("Podaj 2–8 bloków, np. 20%trawa,80%piasek.");
        List<Weighted> output=new ArrayList<>();
        Set<Material> used=new HashSet<>();
        int total=0;
        for(String entry:entries){
            String item=entry.strip();
            int percent=item.indexOf('%'),colon=item.lastIndexOf(':');
            int weight;String block;
            try{
                if(percent>0){
                    weight=Integer.parseInt(item.substring(0,percent).strip());
                    block=item.substring(percent+1);
                }else if(colon>0){
                    block=item.substring(0,colon);
                    weight=Integer.parseInt(item.substring(colon+1).strip());
                }else throw new NumberFormatException();
            }catch(NumberFormatException bad){
                throw new IllegalArgumentException("Wymagany format: 20%trawa,80%piasek.");
            }
            if(weight<1||weight>100)throw new IllegalArgumentException("Udział musi być 1–100%.");
            Material material=block(block);
            if(!used.add(material))throw new IllegalArgumentException("Powtórzony blok: "+block);
            output.add(new Weighted(material,weight));total+=weight;
        }
        if(total!=100)throw new IllegalArgumentException("Suma udziałów musi wynosić 100%.");
        return List.copyOf(output);
    }
    public static Material choose(List<Weighted> palette,int roll){
        if(roll<0||roll>=100)throw new IllegalArgumentException("Wartość losowania poza zakresem.");
        int sum=0;
        for(Weighted item:palette){sum+=item.weight();if(roll<sum)return item.material();}
        throw new IllegalArgumentException("Nieprawidłowa paleta.");
    }
}
