package pl.lokos.core.mascots;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class MascotNameGradientTest {
 @Test void smoothLoopPreservesOnlyTheMascotName(){for(boolean rudi:new boolean[]{true,false}){
  String first=MascotEvents.animatedName(rudi,0);
  assertEquals(rudi?"RUDI":"LUMI",first.replaceAll("&#[A-F0-9]{6}&l",""));
  assertNotEquals(first,MascotEvents.animatedName(rudi,1500));
  assertEquals(first,MascotEvents.animatedName(rudi,6000));
 }}
}
