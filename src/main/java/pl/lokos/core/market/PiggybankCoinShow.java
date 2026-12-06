package pl.lokos.core.market;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.lokos.core.manager.BlockModelDisplay;

/**
 * Purely visual: a big pink piggy bank (core:piggybank_big) and a gold coin that pops up above it,
 * spins, drops into the slit and makes the pig bounce. Called once per second; the client
 * interpolates between the keyframes. Nothing here touches balances, draws or payments.
 */
final class PiggybankCoinShow {
    static final float SCALE=2.0f;
    static final String KEY="pig",PIG_MODEL="core:piggybank_big",COIN_MODEL="core:piggybank_coin";
    private int queued;
    private int step;

    void deposit(){queued=Math.min(queued+1,3);}
    void clear(){queued=0;step=0;}
    /** Lift in blocks that keeps the feet (model y=1) on the block floor for a given scale. */
    static float lift(float scale){return 0.4375f*scale-0.5f;}
    /** Y of a point at model height {@code u} relative to the display origin, in blocks. */
    private static float rise(float u,float scale){return lift(scale)+(u-8f)/16f*scale;}

    void tick(BlockModelDisplay furniture,Location block){
        if(queued==0)return;
        ItemDisplay pig=furniture.display(KEY);
        ItemDisplay coin=furniture.extra(KEY,"coin",COIN_MODEL);
        if(pig==null||coin==null)return;
        switch(step++){
            case 0->coin(coin,21f,0f,0f,0);
            case 1->coin(coin,20f,1f,120f,20);
            case 2->coin(coin,21.5f,1f,240f,20);
            case 3->coin(coin,20f,1f,0f,20);
            case 4->coin(coin,13.5f,1f,0f,20);
            case 5->{
                coin(coin,8.5f,1f,0f,10);
                bounce(pig,1.06f,3);
                Location slit=block.clone().add(.5,lift(SCALE)+0.5+(12.3f-8f)/16f*SCALE,.5);
                for(org.bukkit.entity.Player near:block.getWorld().getNearbyPlayers(slit,24))
                    pl.lokos.core.gui.CoreSounds.play(near,pl.lokos.core.gui.CoreSounds.COIN_DROP,.5f,1f);
                block.getWorld().spawnParticle(Particle.HAPPY_VILLAGER,slit,4,.25,.1,.25,0);
            }
            case 6->bounce(pig,1f,6);
            case 7->{coin(coin,8.5f,0f,0f,0);queued--;step=0;}
            default->throw new IllegalStateException("Nieznany krok animacji monety.");
        }
    }
    private static void coin(ItemDisplay coin,float u,float scale,float yawDegrees,int ticks){
        coin.setInterpolationDelay(0);
        coin.setInterpolationDuration(ticks);
        float s=SCALE*scale;
        coin.setTransformation(new Transformation(new Vector3f(0f,rise(u,SCALE),0f),
                new Quaternionf().rotateY((float)Math.toRadians(yawDegrees)),new Vector3f(s,s,s),new Quaternionf()));
    }
    private static void bounce(ItemDisplay pig,float factor,int ticks){
        float scale=SCALE*factor;
        pig.setInterpolationDelay(0);
        pig.setInterpolationDuration(ticks);
        pig.setTransformation(new Transformation(new Vector3f(0f,lift(scale),0f),new Quaternionf(),
                new Vector3f(scale,scale,scale),new Quaternionf()));
    }
}
