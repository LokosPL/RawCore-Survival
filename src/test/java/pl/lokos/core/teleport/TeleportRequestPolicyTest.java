package pl.lokos.core.teleport;

import org.junit.jupiter.api.Test;
import pl.lokos.core.manager.RankSnapshot;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class TeleportRequestPolicyTest {
    private static RankSnapshot snapshot(UUID id,String role){
        var definitions=new java.util.HashMap<String,RankSnapshot.Rank>();
        definitions.put("gracz",new RankSnapshot.Rank("gracz","","",9999,""));
        definitions.put(role,new RankSnapshot.Rank(role,"","",50,""));
        return new RankSnapshot(Map.copyOf(definitions),
            Map.of("gracz",Set.of("core.commands.tpa")),
            Map.of(id,new RankSnapshot.Grant(role,null)),
            Map.of());
    }
    @Test void allNonAdminRanksMayBeDestinations(){
        for(String role:new String[]{"gracz","premium","media","pomocnik","moderator","vip"}){
            assertFalse(TeleportRequestPolicy.protectedRank(role),role);
            UUID id=UUID.randomUUID();
            assertFalse(TeleportRequestPolicy.protectedTarget(snapshot(id,role),id,false),role);
        }
    }
    @Test void adminAndOwnerAreAlwaysProtectedDestinations(){
        for(String role:new String[]{"admin","administrator","wlasciciel","właściciel","owner"," ADMIN "}){
            assertTrue(TeleportRequestPolicy.protectedRank(role),role);
            UUID id=UUID.randomUUID();
            assertTrue(TeleportRequestPolicy.protectedTarget(snapshot(id,role),id,false),role);
        }
        assertTrue(TeleportRequestPolicy.protectedTarget(null,UUID.randomUUID(),true));
    }
    @Test void sourceRankIsIrrelevantAndPermissionsDoNotBypassTargetLock(){
        UUID recipient=UUID.randomUUID();
        assertTrue(TeleportRequestPolicy.protectedTarget(snapshot(recipient,"admin"),recipient,false));
        assertFalse(TeleportRequestPolicy.protectedTarget(snapshot(recipient,"premium"),recipient,false));
        assertFalse(TeleportRequestPolicy.protectedTarget(null,recipient,false));
    }
}
