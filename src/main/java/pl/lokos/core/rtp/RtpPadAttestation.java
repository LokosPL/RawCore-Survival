package pl.lokos.core.rtp;

import java.util.Objects;
import java.util.UUID;

/**
 * Physical block, signed token and SQL ACTIVE record must agree.
 * Refuses unverified replays, creative copies and stale region actors.
 */
public final class RtpPadAttestation {
    private RtpPadAttestation(){}
    public record Observed(UUID padId,UUID owner,UUID world,int x,int y,int z,
                           RtpPadRepository.Mode mode,boolean physicalBlockMatches,
                           boolean authenticated,boolean rankAllowed){}
    public static boolean authentic(RtpPadRepository.Pad sql,
                                   RtpPadPermit.Token signed,Observed observed){
        return sql!=null&&signed!=null&&observed!=null
                &&observed.physicalBlockMatches()
                &&observed.authenticated()&&observed.rankAllowed()
                &&Objects.equals(sql.id(),signed.id())
                &&Objects.equals(sql.id(),observed.padId())
                &&Objects.equals(sql.owner(),signed.issuedTo())
                &&Objects.equals(sql.owner(),observed.owner())
                &&Objects.equals(sql.world(),observed.world())
                &&sql.x()==observed.x()&&sql.y()==observed.y()&&sql.z()==observed.z()
                &&sql.mode()==signed.mode()&&sql.mode()==observed.mode();
    }
}
