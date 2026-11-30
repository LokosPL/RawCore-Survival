package pl.lokos.core.rtp;

/** Pure membership gate used at scheduling, countdown and SQL commit boundaries. */
public final class RtpPartyPolicy {
    private RtpPartyPolicy(){}
    public static boolean hasMinimum(boolean group,int activeMembers){
        return activeMembers >= (group ? 2 : 1);
    }
}
