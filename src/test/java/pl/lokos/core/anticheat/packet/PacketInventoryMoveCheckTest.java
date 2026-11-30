package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketInventoryMoveCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,long grace,boolean open){
        var inv=new PacketPlayerData.InventoryFrame(open,1_000_000L,true,1);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,PacketPlayerData.CombatFrame.UNREADY,
                PacketPlayerData.MiningFrame.UNREADY,PacketPlayerData.PlacementFrame.UNREADY,
                inv);
    }
    @Test void sustainedMovementDuringChestOpenRaisesVlAndBlocksClicks(){
        var c=new PacketInventoryMoveCheck();var cfg=PacketAcSettings.motionDefaults("INVENTORYMOVE");
        c.input(true,false,false,false,false,false,false);
        boolean mitigated=false;
        for(int t=1;t<=40;t++){
            int flags=c.tick(f(t,50,0,true),cfg,PacketAcSettings.inventoryMoveDefaults(),
                    .2,0,true,true);
            if((flags&PacketFlyCheck.MITIGATE)!=0)mitigated=true;
        }
        assertTrue(c.vl()>=5);
        assertTrue(mitigated&&c.blockClicks());
    }
    @Test void normalInventoryClicksAt200msNeverIncreaseVl(){
        var c=new PacketInventoryMoveCheck();var cfg=PacketAcSettings.motionDefaults("INVENTORYMOVE");
        for(int t=1;t<=60;t++)
            assertEquals(0,c.tick(f(t,200,0,true),cfg,
                    PacketAcSettings.inventoryMoveDefaults(),0,0,true,true));
        assertEquals(0,c.vl());
    }
    @Test void joinOrTeleportGraceIgnoresMovementAfterLag(){
        var c=new PacketInventoryMoveCheck();var cfg=PacketAcSettings.motionDefaults("INVENTORYMOVE");
        c.input(true,false,false,false,false,false,false);
        for(int t=1;t<=40;t++)
            assertEquals(0,c.tick(f(t,500,41,true),cfg,
                    PacketAcSettings.inventoryMoveDefaults(),.2,0,true,true));
    }
    @Test void ownWindowZeroIsObservedUntilClose(){
        var c=new PacketInventoryMoveCheck();var cfg=PacketAcSettings.motionDefaults("INVENTORYMOVE");
        c.click(0,100);c.input(true,false,false,false,false,false,false);
        for(int t=100;t<125;t++)
            c.tick(f(t,50,0,false),cfg,PacketAcSettings.inventoryMoveDefaults(),
                    .2,0,true,true);
        assertTrue(c.vl()>0);
        c.closeWindow(0);
        assertFalse(c.blockClicks());
    }
}
