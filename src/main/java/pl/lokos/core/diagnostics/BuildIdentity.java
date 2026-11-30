package pl.lokos.core.diagnostics;

import org.bukkit.plugin.java.JavaPlugin;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Properties;

/** Identify the loaded artifact, rather than inferring it from the plugin version. */
public final class BuildIdentity {
    private BuildIdentity(){}
    private static String cached;
    public static synchronized String describe(JavaPlugin plugin){
        if(cached!=null)return cached;
        Properties metadata=new Properties();
        try(var input=BuildIdentity.class.getResourceAsStream("/rawcore-build.properties")){
            // The build note is written in UTF-8 (Polish letters); Properties.load(InputStream) would read ISO-8859-1.
            if(input!=null)metadata.load(new java.io.InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8));
        }catch(java.io.IOException ignored){}
        String hash="niedostępny (uruchomiono katalog klas)";
        try{
            Path jar=Path.of(BuildIdentity.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if(Files.isRegularFile(jar)){
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                try(var input=Files.newInputStream(jar)){byte[] block=new byte[65536];int size;
                    while((size=input.read(block))!=-1)digest.update(block,0,size);}
                hash=HexFormat.of().formatHex(digest.digest());
            }
        }catch(Exception failure){hash="nie odczytano: "+failure.getClass().getSimpleName();}
        cached="Core "+plugin.getPluginMeta().getVersion()+" | build="+metadata.getProperty("build","nieoznaczony")
                +" | baza="+metadata.getProperty("base-commit","nieoznaczona")
                +" | źródła="+metadata.getProperty("source-sha256","nieoznaczone")+" | JAR SHA-256="+hash;
        return cached;
    }
}
