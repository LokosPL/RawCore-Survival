package pl.lokos.core.build;

/**
 * Computes the world-space bounding box of an unrotated schematic centered
 * on the block selected by the operator's crosshair.
 *
 * For even-sized axes two blocks share the geometric center: the targeted
 * block is the lower-index middle block (e.g. width 4 -> target is index 1).
 * The saved Sponge Offset is intentionally ignored when centering.
 */
public final class SchematicPlacement {
    private SchematicPlacement() {}

    public record Bounds(int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {}

    /** Horizontal center on the aimed block, bottom one block above its surface. */
    public static Bounds onSurface(int width,int height,int depth,int x,int y,int z){
        try{
            Bounds horizontal=centered(width,1,depth,x,y,z);
            int bottom=Math.addExact(y,1);
            if(height<1||(long)width*height*depth>SpongeSchematicCodec.MAX_BLOCKS)
                throw new IllegalArgumentException("Nieprawidłowe wymiary schematu.");
            return new Bounds(horizontal.minX(),bottom,horizontal.minZ(),
                    horizontal.maxX(),Math.addExact(bottom,height-1),horizontal.maxZ());
        }catch(ArithmeticException overflow){
            throw new IllegalArgumentException("Schemat wykracza poza współrzędne świata.");
        }
    }

    public static Bounds centered(int width,int height,int depth,
                                  int targetX,int targetY,int targetZ){
        if(width<1||height<1||depth<1||width>65535||height>65535||depth>65535
                ||(long)width*height*depth>SpongeSchematicCodec.MAX_BLOCKS)
            throw new IllegalArgumentException("Nieprawidłowe wymiary schematu.");
        try {
            int minX=Math.subtractExact(targetX,(width-1)/2);
            int minY=Math.subtractExact(targetY,(height-1)/2);
            int minZ=Math.subtractExact(targetZ,(depth-1)/2);
            return new Bounds(minX,minY,minZ,
                    Math.addExact(minX,width-1),
                    Math.addExact(minY,height-1),
                    Math.addExact(minZ,depth-1));
        }catch(ArithmeticException overflow){
            throw new IllegalArgumentException("Schemat wykracza poza dozwolone współrzędne świata.");
        }
    }
}
