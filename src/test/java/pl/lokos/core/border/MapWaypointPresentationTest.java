package pl.lokos.core.border;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapWaypointPresentationTest {
    @Test void pinIsAnActualPackGlyphAndOrdinaryTextDoesNotInheritItsFont(){
        Component label=MapWaypointPresentation.label(true,true,-12,7,12345,"NE");
        String plain=PlainTextComponentSerializer.plainText().serialize(label);
        assertTrue(plain.contains(Character.toString(0xEAF1)));assertFalse(plain.contains("\\uEAF1"));
        assertTrue(plain.contains("12 345 bloków"));assertTrue(plain.contains("CEL WYPRAWY"));
        assertNull(label.font(),"The font belongs to the pin child, not the root");
        checkFonts(label,null);
    }
    private void checkFonts(Component c,Key inherited){
        Key effective=c.font()==null?inherited:c.font();
        if(c instanceof TextComponent text&&!text.content().isBlank()){
            boolean pin=text.content().contains(Character.toString(0xEAF1));
            assertEquals(Key.key(pin?"core:map_symbols":"minecraft:default"),effective,text.content());
        }
        for(Component child:c.children())checkFonts(child,effective);
    }
    @Test void fallbackAndHeadingRemainReadableWithoutAnyResourcePack(){
        String label=PlainTextComponentSerializer.plainText().serialize(MapWaypointPresentation.label(false,false,1,-2,2500,"S"));
        assertFalse(label.contains(Character.toString(0xEAF1)));assertTrue(label.contains("PODGLĄD SEKTORA"));
        String heading=PlainTextComponentSerializer.plainText().serialize(MapWaypointPresentation.heading(1,-2,2500,MapWaypointProjection.bearing(0,-100,0),false));
        assertTrue(heading.startsWith("↓"));assertTrue(heading.contains("2 500 bloków"));assertTrue(heading.contains("N"));
        String arrived=PlainTextComponentSerializer.plainText().serialize(MapWaypointPresentation.heading(1,-2,0,null,true));
        assertTrue(arrived.contains("Sektor odnaleziony"));assertTrue(arrived.contains("/mapa stop"));
    }
    @Test void fixedMarkerAndExplorationRowNameTheSectorAndTheThirtyPercentGoal(){
        Component marker=MapWaypointPresentation.anchor(true,4,-3,95);
        String plain=PlainTextComponentSerializer.plainText().serialize(marker);
        assertTrue(plain.contains("TWÓJ CEL"));assertTrue(plain.contains("Sektor X 1152, Z -640"));assertTrue(plain.contains("95 bloków"));
        checkFonts(marker,null);
        String row=MapWaypointPresentation.explore(4,-3,12,30,.4,true);
        assertTrue(row.contains("Zbadaj 30% sektora X 1152, Z -640"));assertTrue(row.contains("12%"));
        assertEquals(20,row.chars().filter(c->c=='|').count(),"The progress bar always has 20 segments");
        assertTrue(MapWaypointPresentation.explore(4,-3,12,30,.4,false).startsWith("&#FFE47AWróć do sektora X 1152, Z -640"));
    }
    @Test void undiscoveredSectorHintShowsProgressTowardsThirtyPercent(){
        String row=MapWaypointPresentation.sectorHint(-2,7,15,30,.5);
        assertTrue(row.contains("Nieodkryty sektor X -384, Z 1920"));assertTrue(row.contains("15%"));assertTrue(row.contains("30%"));
        assertEquals(20,row.chars().filter(c->c=='|').count());
    }
}
