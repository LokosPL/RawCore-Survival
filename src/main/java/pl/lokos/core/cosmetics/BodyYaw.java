package pl.lokos.core.cosmetics;

/** Model obrotu ciała gracza jak w grze (LivingEntity.tickHeadTurn): ciało podąża za ruchem, głowa max 75° od ciała. */
public final class BodyYaw {
    private BodyYaw(){}
    public static float wrap(float degrees){
        float d=degrees%360f;
        if(d>=180f)d-=360f;
        if(d<-180f)d+=360f;
        return d;
    }
    /** Kierunek ruchu (yaw Minecrafta) z przesunięcia w osiach x/z. */
    public static float moveYaw(double dx,double dz){return (float)(Math.atan2(dz,dx)*57.29577951308232)-90f;}
    /** Jeden tick serwera. {@code moving} = gracz idzie, {@code moveYaw} = kierunek ruchu. */
    public static float step(float body,float head,boolean moving,float moveYaw){
        float target=moving?moveYaw:body;
        body+=wrap(target-body)*0.3f;
        float diff=wrap(head-body);
        if(diff<-75f)diff=-75f;
        if(diff>=75f)diff=75f;
        body=head-diff;
        if(diff*diff>2500f)body+=diff*0.2f;
        return body;
    }
}
