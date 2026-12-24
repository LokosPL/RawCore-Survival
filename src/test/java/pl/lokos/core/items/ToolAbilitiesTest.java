package pl.lokos.core.items;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The forester's axe takes a grown tree and nothing a player has built. */
class ToolAbilitiesTest {
    private record At(int x,int y,int z){}
    private final Map<At,Material> world=new HashMap<>();private final Set<At> natural=new HashSet<>();private final Map<At,Block> blocks=new HashMap<>();

    private Block at(int x,int y,int z){return blocks.computeIfAbsent(new At(x,y,z),at->(Block)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Block.class},(self,method,args)->switch(method.getName()){
        case "getType"->world.getOrDefault(at,Material.AIR);
        case "getX"->at.x();case "getY"->at.y();case "getZ"->at.z();
        case "getRelative"->at(at.x()+(int)args[0],at.y()+(int)args[1],at.z()+(int)args[2]);
        case "getBlockData"->data(at);
        case "hashCode"->at.hashCode();case "equals"->self==args[0];case "toString"->at.toString();
        default->throw new UnsupportedOperationException(method.getName());
    }));}
    private BlockData data(At at){
        boolean leaves=world.getOrDefault(at,Material.AIR)==Material.OAK_LEAVES;
        return (BlockData)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{leaves?Leaves.class:BlockData.class},(self,method,args)->{
            if(method.getName().equals("isPersistent"))return !natural.contains(at);
            throw new UnsupportedOperationException(method.getName());
        });
    }
    private void set(int x,int y,int z,Material type){world.put(new At(x,y,z),type);}
    private void crown(boolean grown){for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(x!=0||z!=0){set(x,5,z,Material.OAK_LEAVES);if(grown)natural.add(new At(x,5,z));}}

    @Test void aGrownTreeFallsFromTheCutUpwards(){
        for(int y=0;y<6;y++)set(0,y,0,Material.OAK_LOG);
        crown(true);
        var logs=ToolAbilities.tree(at(0,2,0));
        assertEquals(List.of(3,4,5),logs.stream().map(Block::getY).toList(),"The stump below the cut stays, the lowest log goes first");
    }
    @Test void aHouseOfLogsWithPlacedLeavesStays(){
        for(int x=0;x<5;x++)for(int y=0;y<4;y++)set(x,y,0,Material.OAK_LOG);
        crown(false);
        assertTrue(ToolAbilities.tree(at(0,0,0)).isEmpty());
        natural.clear();world.keySet().removeIf(at->world.get(at)==Material.OAK_LEAVES);
        assertTrue(ToolAbilities.tree(at(0,0,0)).isEmpty());
    }
    @Test void oneSwingNeverTakesAWholeForest(){
        for(int x=-20;x<=20;x++)for(int z=-20;z<=20;z++)set(x,1,z,Material.OAK_LOG);
        crown(true);for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){set(x,2,z,Material.OAK_LEAVES);natural.add(new At(x,2,z));}
        var logs=ToolAbilities.tree(at(0,1,0));
        assertFalse(logs.isEmpty());assertTrue(logs.size()<ToolAbilities.TREE+27);
        assertTrue(logs.stream().allMatch(log->Math.abs(log.getX())<=ToolAbilities.TREE_RADIUS&&Math.abs(log.getZ())<=ToolAbilities.TREE_RADIUS));
    }
    @Test void theShovelLeavesTheFloorAlone(){
        int feet=64;
        assertEquals(64,ToolAbilities.lowest(64,feet),"The lower block of a wall: it and two above");
        assertEquals(64,ToolAbilities.lowest(65,feet),"The block at the eyes: the same three rows");
        assertEquals(65,ToolAbilities.lowest(66,feet),"Higher up the clicked block is in the middle");
        assertEquals(62,ToolAbilities.lowest(62,feet),"From an edge: nothing under the clicked block");
    }
}
