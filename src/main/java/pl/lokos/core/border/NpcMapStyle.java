package pl.lokos.core.border;

import org.bukkit.map.MapPalette;

/** Board-only presentation: a framed 384 x 384 atlas with a north marker. The atlas data itself is untouched. */
final class NpcMapStyle {
    private static final int SIZE=384;
    @SuppressWarnings("deprecation")
    private static final byte DARK=MapPalette.matchColor(24,28,34),GOLD=MapPalette.matchColor(212,175,55),
            EDGE=MapPalette.matchColor(52,58,66),LIGHT=MapPalette.matchColor(250,250,247);
    private static final String[] NORTH={
            "X...X",
            "XX..X",
            "X.X.X",
            "X..XX",
            "X...X"};
    private NpcMapStyle(){}

    /**
     * Which part of the 384 px world atlas the board shows. A large world (e.g. 14 500 blocks) squeezes a
     * sector into ~3 px, so the board zooms in (up to 4x) on the area this viewer has discovered.
     */
    record View(int x,int y,int zoom){
        static final View WHOLE=new View(0,0,1);
        int size(){return SIZE/zoom;}
        /** Board pixel -> world-atlas pixel. */
        int atlasX(int boardX){return Math.clamp(x+boardX/zoom,0,SIZE-1);}
        int atlasY(int boardY){return Math.clamp(y+boardY/zoom,0,SIZE-1);}
    }
    /**
     * @param blocksPerPixel world blocks per atlas pixel
     * @param homeX atlas pixel the view prefers to contain (spawn / border centre)
     */
    static View view(byte[] atlas,byte fog,double blocksPerPixel,int homeX,int homeY){
        int maxZoom=Math.clamp((int)Math.floor(blocksPerPixel/8),1,4);
        if(maxZoom==1)return View.WHOLE;
        int minX=homeX,maxX=homeX,minY=homeY,maxY=homeY;
        if(atlas!=null&&atlas.length==SIZE*SIZE){
            int palette=Byte.toUnsignedInt(fog);
            for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++){
                int c=Byte.toUnsignedInt(atlas[y*SIZE+x]);
                if((c&~3)==(palette&~3))continue; // fog and its centre dots
                if(x<minX)minX=x;if(x>maxX)maxX=x;if(y<minY)minY=y;if(y>maxY)maxY=y;
            }
        }
        int span=Math.max(maxX-minX,maxY-minY)+24; // a margin of undiscovered land around the discoveries
        int zoom=Math.clamp(SIZE/Math.max(1,span),1,maxZoom);
        if(zoom==1)return View.WHOLE;
        int size=SIZE/zoom,cx=(minX+maxX)/2,cy=(minY+maxY)/2;
        return new View(Math.clamp(cx-size/2,0,SIZE-size),Math.clamp(cy-size/2,0,SIZE-size),zoom);
    }
    /** The view, enlarged to the full board with crisp nearest-neighbour pixels, then framed. */
    static byte[] framed(byte[] atlas,byte fog,View view){
        if(atlas==null||atlas.length!=SIZE*SIZE||view.zoom()==1)return framed(atlas,fog);
        byte[] zoomed=new byte[SIZE*SIZE];
        for(int y=0;y<SIZE;y++){
            int row=view.atlasY(y)*SIZE;
            for(int x=0;x<SIZE;x++)zoomed[y*SIZE+x]=atlas[row+view.atlasX(x)];
        }
        return framed(zoomed,fog);
    }

    /** Gold frame around the viewer's current target sector, given in world-atlas pixels (exclusive end). */
    static void target(byte[] board,View view,double fromX,double fromY,double toX,double toY){
        if(board==null||board.length!=SIZE*SIZE)return;
        int x0=(int)Math.floor((fromX-view.x())*view.zoom()),y0=(int)Math.floor((fromY-view.y())*view.zoom());
        int x1=(int)Math.ceil((toX-view.x())*view.zoom())-1,y1=(int)Math.ceil((toY-view.y())*view.zoom())-1;
        // Keep it visible even when a sector is only a few pixels wide.
        if(x1-x0<5){int c=(x0+x1)/2;x0=c-2;x1=c+3;}
        if(y1-y0<5){int c=(y0+y1)/2;y0=c-2;y1=c+3;}
        if(x1<7||y1<7||x0>SIZE-8||y0>SIZE-8)return;
        x0=Math.max(7,x0);y0=Math.max(7,y0);x1=Math.min(SIZE-8,x1);y1=Math.min(SIZE-8,y1);
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
            int edge=Math.min(Math.min(x-x0,y-y0),Math.min(x1-x,y1-y));
            if(edge<2)board[y*SIZE+x]=GOLD;else if(edge==2)board[y*SIZE+x]=DARK;
        }
    }

    static byte[] framed(byte[] atlas,byte fog){
        byte[] out=new byte[SIZE*SIZE];
        if(atlas!=null&&atlas.length==SIZE*SIZE)System.arraycopy(atlas,0,out,0,out.length);
        else java.util.Arrays.fill(out,fog);
        for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++){
            int edge=Math.min(Math.min(x,y),Math.min(SIZE-1-x,SIZE-1-y));
            if(edge<4)out[y*SIZE+x]=DARK;
            else if(edge<6)out[y*SIZE+x]=GOLD;
            else if(edge<7)out[y*SIZE+x]=EDGE;
        }
        // "N" badge in the top centre, so the north-up orientation is obvious.
        int bx=SIZE/2-9,by=9;
        for(int y=0;y<15;y++)for(int x=0;x<18;x++)out[(by+y)*SIZE+bx+x]=(x==0||y==0||x==17||y==14)?GOLD:DARK;
        for(int y=0;y<5;y++)for(int x=0;x<5;x++)if(NORTH[y].charAt(x)=='X')
            for(int dy=0;dy<2;dy++)for(int dx=0;dx<2;dx++)out[(by+3+y*2+dy)*SIZE+bx+4+x*2+dx]=LIGHT;
        return out;
    }
}
