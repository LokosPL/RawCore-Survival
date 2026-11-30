package pl.lokos.core.security;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class InventoryGraphRegressionTest {
    @Test void cyclesAndSharedReferencesDoNotConsumeDepthOrNodeBudget(){
        List<Object> cycle=new ArrayList<>();cycle.add(cycle);
        assertDoesNotThrow(()->InventoryPacketLimits.components(cycle));
        List<Object> wide=new ArrayList<>();List<Object> leaf=List.of("Core PDC","lore","custom_model_data");
        for(int i=0;i<128;i++)wide.add(Collections.nCopies(128,leaf));
        assertDoesNotThrow(()->InventoryPacketLimits.components(wide));
    }
    @Test void sharedObjectAtShorterPathIsVisitedBeforeDeepAlias(){
        Object leaf=List.of("book");Object alias=leaf;
        for(int i=0;i<16;i++)alias=List.of(alias);
        Object root=List.of(leaf,alias);
        assertDoesNotThrow(()->InventoryPacketLimits.components(root));
    }
    @Test void itemSubclassesAndServerPrototypeDoNotConsumeClientPayloadBudget(){
        Object serverGraph="registry";for(int i=0;i<30;i++)serverGraph=List.of(serverGraph);
        var item=new net.minecraft.world.item.Item.BlockItem(serverGraph);
        var stack=new net.minecraft.world.item.ItemStack(item,serverGraph,Map.of("custom_name","Core RTP", "custom_data",Map.of("signature","signed")));
        assertDoesNotThrow(()->InventoryPacketLimits.components(item));
        assertDoesNotThrow(()->InventoryPacketLimits.components(stack));
        Object tooDeep="client";for(int i=0;i<18;i++)tooDeep=List.of(tooDeep);
        var oversized=new net.minecraft.world.item.ItemStack(item,serverGraph,tooDeep);
        assertThrows(InventoryPacketLimits.Rejected.class,()->InventoryPacketLimits.components(oversized));
    }
    @Test void legalBookAndNestedContainerPayloadsPass(){
        var pages=new ArrayList<Object>();for(int i=0;i<100;i++)pages.add(Map.of("raw","strona "+i,"filtered",Optional.empty()));
        Object book=Map.of("title","Core","pages",pages,"custom_data",Map.of("core:key","signed-test-value"));
        Object box=Map.of("container",List.of(book,Map.of("custom_model_data",List.of(1,2,3))));
        assertDoesNotThrow(()->InventoryPacketLimits.components(box));
    }
    @Test void realLimitsStillRejectDistinctDepthNodesAndByteSizes(){
        Object deep="x";for(int i=0;i<18;i++)deep=List.of(deep);Object payload=deep;
        assertThrows(InventoryPacketLimits.Rejected.class,()->InventoryPacketLimits.components(payload));
        var nodes=new ArrayList<Object>();for(int i=0;i<128;i++){var row=new ArrayList<>();for(int j=0;j<128;j++)row.add(new Object());nodes.add(row);}
        assertThrows(InventoryPacketLimits.Rejected.class,()->InventoryPacketLimits.components(nodes));
        assertThrows(InventoryPacketLimits.Rejected.class,()->InventoryPacketLimits.components(new long[8193]));
        assertThrows(InventoryPacketLimits.Rejected.class,()->InventoryPacketLimits.components(Collections.nCopies(257,"x")));
    }
    private static void integer(io.netty.buffer.ByteBuf b,int value){do{int next=value&127;value>>>=7;b.writeByte(next|(value==0?0:128));}while(value!=0);}
    @Test void correctEmptyWindowHeadersAndMalformedCountsAcrossContainerFormats(){
        for(boolean varint:List.of(false,true)){
            var b=Unpooled.buffer();try{
                integer(b,13);if(varint)integer(b,300);else b.writeByte(1);
                integer(b,0);b.writeShort(1);b.writeByte(0);integer(b,0);integer(b,0);integer(b,0);
                var wire=new InventoryPacketLimits.Wire(13,varint);
                assertDoesNotThrow(()->InventoryPacketLimits.frame(b,wire));
                assertDoesNotThrow(()->new InventoryComponentReader(wire,id->null).validate(b));
                b.setByte(varint?8:7,255);
                assertThrows(RuntimeException.class,()->new InventoryComponentReader(wire,id->null).validate(b));
            }finally{b.release();}
        }
    }
}
