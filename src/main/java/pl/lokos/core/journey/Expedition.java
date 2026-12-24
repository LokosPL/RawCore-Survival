package pl.lokos.core.journey;

import java.util.*;

public record Expedition(UUID id,UUID player,String name,UUID world,double campX,double campY,double campZ,
                         List<Point> route,int step,int kills,String state,long started,long expires,byte[] reward,long revision) {
    public static final int DAILY=3;
    public static final long FEE=10_000,REWARD=50_000,DURATION=20*60_000L;
    public record Point(String name,int x,int z,int radius){
        public boolean contains(double atX,double atZ){return Math.pow(atX-x,2)+Math.pow(atZ-z,2)<=Math.pow(radius,2);}
    }
    public Expedition{route=List.copyOf(route);reward=reward.clone();}
    public byte[] reward(){return reward.clone();}
    public boolean running(long now){return state.equals("RUNNING")&&now<expires;}
    public boolean objectives(){return step==3&&kills>=5;}
    public boolean camp(UUID world,double x,double y,double z){return this.world.equals(world)&&Math.pow(x-campX,2)+Math.pow(y-campY,2)+Math.pow(z-campZ,2)<=16*16;}
}
