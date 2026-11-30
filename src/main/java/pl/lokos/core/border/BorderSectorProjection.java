package pl.lokos.core.border;

/**
 * Square 5x5 viewport centred on the actual WorldBorder centre.
 * The middle 3x3 cells represent exactly the currently accessible
 * current x current square; the outside ring previews the next expansion.
 *
 * The viewport intentionally zooms with the current border rather than
 * falsely implying that its 25 cells cover the entire maximum world.
 */
public final class BorderSectorProjection {
    public static final int SIDE=5;
    public enum Zone { CURRENT, NEXT, OUTSIDE }
    public record Cell(Zone zone,double fromX,double toX,double fromZ,double toZ) {
        public boolean empty(){return fromX>=toX||fromZ>=toZ;}
    }

    private BorderSectorProjection(){}

    public static Cell cell(double centerX,double centerZ,
                            int currentDiameter,int nextDiameter,int col,int row){
        if(!Double.isFinite(centerX)||!Double.isFinite(centerZ)
                ||currentDiameter<1||nextDiameter<currentDiameter
                ||col<0||col>=SIDE||row<0||row>=SIDE)
            throw new IllegalArgumentException("Invalid map sector geometry");
        currentDiameter=Math.min(currentDiameter,WorldMapBounds.DIAMETER);
        nextDiameter=Math.min(nextDiameter,WorldMapBounds.DIAMETER);
        // Exact square scale for both axes; 3 middle cells span the real border.
        double cellSize=currentDiameter/3.0;
        double x1=centerX+(col-2.5)*cellSize;
        double z1=centerZ+(row-2.5)*cellSize;
        double x2=x1+cellSize,z2=z1+cellSize;
        double currentHalf=currentDiameter/2.0;
        double nextHalf=nextDiameter/2.0;
        double tolerance=Math.max(1e-8,cellSize*1e-10);
        boolean fullyAccessible=x1>=centerX-currentHalf-tolerance
                &&x2<=centerX+currentHalf+tolerance
                &&z1>=centerZ-currentHalf-tolerance
                &&z2<=centerZ+currentHalf+tolerance;
        boolean upcoming=nextDiameter>currentDiameter
                &&x1<centerX+nextHalf&&x2>centerX-nextHalf
                &&z1<centerZ+nextHalf&&z2>centerZ-nextHalf;
        double clippedX1=Math.max(-WorldMapBounds.RADIUS,Math.min(WorldMapBounds.RADIUS,x1));
        double clippedX2=Math.max(-WorldMapBounds.RADIUS,Math.min(WorldMapBounds.RADIUS,x2));
        double clippedZ1=Math.max(-WorldMapBounds.RADIUS,Math.min(WorldMapBounds.RADIUS,z1));
        double clippedZ2=Math.max(-WorldMapBounds.RADIUS,Math.min(WorldMapBounds.RADIUS,z2));
        boolean empty=clippedX1>=clippedX2||clippedZ1>=clippedZ2;
        return new Cell(empty?Zone.OUTSIDE:fullyAccessible?Zone.CURRENT:
                upcoming?Zone.NEXT:Zone.OUTSIDE,clippedX1,clippedX2,clippedZ1,clippedZ2);
    }
}
