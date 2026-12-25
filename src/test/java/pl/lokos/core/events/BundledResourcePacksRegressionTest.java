package pl.lokos.core.events;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import static org.junit.jupiter.api.Assertions.*;

/** All real content-addressed ZIPs are shipped in the test classpath by Maven. */
class BundledResourcePacksRegressionTest {
    @Test void genuineReleasesFromJarAllLoadTogether() throws Exception {
        var packs=new BundledResourcePacks(getClass().getClassLoader());
        assertTrue(packs.rejected().isEmpty(),()->"Rejected releases: "+packs.rejected());
        assertEquals(8,packs.entries().size());
        assertEquals(8,packs.files().size());
        assertTrue(packs.entries().stream().anyMatch(e->e.minProtocol()==778));
        assertTrue(packs.entries().stream().anyMatch(e->e.minProtocol()==771));
        assertTrue(packs.entries().stream().allMatch(e->e.minProtocol()>=771&&e.maxProtocol()<=779));
    }
    @Test void invalidHistoricalReleaseDoesNotDisableNativePack() throws Exception {
        ClassLoader damaged=new ClassLoader(getClass().getClassLoader()){
            @Override public InputStream getResourceAsStream(String path){
                if(path.startsWith("resourcepacks/Core-RawCraft-1.21.6-")
                        ||path.startsWith("resourcepacks/Lobby-RawCraft-1.21.6-"))
                    return new ByteArrayInputStream(new byte[]{0,1,2,3});
                return super.getResourceAsStream(path);
            }
        };
        var packs=new BundledResourcePacks(damaged);
        assertEquals(1,packs.rejected().size());
        assertEquals(771,packs.rejected().getFirst().protocol());
        assertEquals(7,packs.entries().size());
        assertTrue(packs.entries().stream().anyMatch(e->e.minProtocol()==778));
        assertFalse(packs.entries().stream().anyMatch(e->e.minProtocol()==771));
    }
    @Test void everyOfficialStableClientSelectsExactlyItsOwnPackFormat() throws Exception {
        record Client(String version,int protocol,int major,int minor) {}
        var clients=java.util.List.of(new Client("1.21.6",771,63,0),
                new Client("1.21.7",772,64,0),new Client("1.21.8",772,64,0),
                new Client("1.21.9",773,69,0),new Client("1.21.10",773,69,0),
                new Client("1.21.11",774,75,0),new Client("26.1",775,84,0),
                new Client("26.1.1",775,84,0),new Client("26.1.2",775,84,0),
                new Client("26.2",776,88,0),new Client("26.3",777,97,1),new Client("26.4",778,104,0),new Client("26.4.1",779,104,0));
        var packs=new BundledResourcePacks(getClass().getClassLoader());
        for(var client:clients){
            assertEquals(client.protocol(),pl.lokos.core.versions.ProtocolCatalog.protocol(client.version()));
            var matches=packs.entries().stream().filter(p->client.protocol()>=p.minProtocol()&&client.protocol()<=p.maxProtocol()).toList();
            assertEquals(1,matches.size(),client.version());
            assertEquals(client.major(),matches.getFirst().formatMajor(),client.version());
            assertEquals(client.minor(),matches.getFirst().formatMinor(),client.version());
        }
    }
}
