package pl.lokos.core.diagnostics;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Map;

/**
 * Reads Paper's own anti-xray switch (config/paper-world-defaults.yml → anticheat.anti-xray) once at start.
 * X-ray mods ignore resource packs; only the server can hide ores from them, so a disabled engine is reported.
 * Read-only: never edits Paper's configuration.
 */
public final class AntiXrayCheck {
    public record Result(boolean enabled,int engineMode,String detail){}
    private AntiXrayCheck(){}

    public static Result read(Path serverRoot){
        Path file=serverRoot.resolve("config").resolve("paper-world-defaults.yml");
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return new Result(false,0,"brak pliku "+file);
        try{return parse(Files.readString(file,StandardCharsets.UTF_8));}
        catch(IOException|RuntimeException unreadable){return new Result(false,0,"nieczytelny "+file.getFileName()+": "+unreadable.getMessage());}
    }
    static Result parse(String yaml){
        Object root=new Yaml().load(yaml);
        Object anticheat=root instanceof Map<?,?> m?m.get("anticheat"):null;
        Object xray=anticheat instanceof Map<?,?> a?a.get("anti-xray"):null;
        if(!(xray instanceof Map<?,?> x))return new Result(false,0,"brak sekcji anticheat.anti-xray");
        boolean enabled=Boolean.TRUE.equals(x.get("enabled"))||"true".equalsIgnoreCase(String.valueOf(x.get("enabled")));
        int mode;
        try{mode=Integer.parseInt(String.valueOf(x.get("engine-mode")));}catch(NumberFormatException missing){mode=1;}
        return new Result(enabled,mode,enabled?"tryb "+mode:"wyłączony");
    }
    public static String advice(Result result){
        if(result.enabled()&&result.engineMode()>=2)return "Anti-xray Paper: włączony (tryb "+result.engineMode()+"; gracz z X-rayem widzi wszędzie fałszywe rudy).";
        if(result.enabled())return "Anti-xray Paper: włączony w trybie 1 (rudy ukryte jako kamień). Tryb 2 lub 3 skuteczniej myli X-ray: "
                +"config/paper-world-defaults.yml → anticheat.anti-xray.engine-mode: 2.";
        return "Anti-xray Paper: "+result.detail()+". X-ray (mody) omija paczkę zasobów; włącz anticheat.anti-xray.enabled: true i engine-mode: 2 "
                +"w config/paper-world-defaults.yml, potem restart.";
    }
}
