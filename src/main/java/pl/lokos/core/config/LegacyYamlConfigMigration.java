package pl.lokos.core.config;

import com.google.gson.JsonObject;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.*;

/**
 * Non-destructive legacy YAML to Config.json migration.
 * YAML files are archived only after successful SQL and runtime startup.
 */
public final class LegacyYamlConfigMigration {
    private LegacyYamlConfigMigration(){}
    public static void apply(Path directory,JsonObject target){
        migrateBackup(directory,target);
        migrateShop(directory,target);
        migrateResourcePack(directory,target);
        // Upgrade only the stock Core delivery. Preserve a private server's CDN.
        if(!target.has("resourcePackUseBundled")){
            String url=target.has("resourcePackUrl")?target.get("resourcePackUrl").getAsString():"";
            target.addProperty("resourcePackUseBundled",url.isBlank()
                    ||pl.lokos.core.events.PackReleasePolicy.managed(url));
        }
    }
    private static YamlConfiguration read(Path root,String name){
        Path file=root.resolve(name);
        if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS))return null;
        if(Files.isSymbolicLink(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
            throw new IllegalStateException("Niebezpieczny plik migracji: "+name);
        return YamlConfiguration.loadConfiguration(file.toFile());
    }
    private static void migrateBackup(Path root,JsonObject target){
        var yaml=read(root,"config.yml");
        if(yaml!=null&&!target.has("backupEscrowDropCapture"))
            target.addProperty("backupEscrowDropCapture",
                    yaml.getBoolean("backup.escrow-drop-capture",false));
    }
    private static void migrateShop(Path root,JsonObject target){
        var yaml=read(root,"itemshop-goal.yml");
        if(yaml==null)return;
        if(!target.has("itemShopGoalEnabled"))
            target.addProperty("itemShopGoalEnabled",yaml.getBoolean("enabled",true));
        if(!target.has("itemShopGoalTargetZl"))
            target.addProperty("itemShopGoalTargetZl",yaml.getLong("target-zl",340L));
        if(!target.has("itemShopGoalCampaignStartMs"))
            target.addProperty("itemShopGoalCampaignStartMs",
                    yaml.getLong("campaign-start-ms",0L));
    }
    private static void migrateResourcePack(Path root,JsonObject target){
        var yaml=read(root,"resourcepack.yml");
        if(yaml==null)return;
        if(!target.has("resourcePackEnabled"))
            target.addProperty("resourcePackEnabled",yaml.getBoolean("enabled",true));
        if(!target.has("resourcePackRequired"))
            target.addProperty("resourcePackRequired",yaml.getBoolean("required",true));
        String oldUrl=yaml.getString("url","");
        String oldSha=yaml.getString("sha1","");
        // Retain the previous safe upgrade for official Core resource packs;
        // a custom URL or CDN is NEVER overwritten.
        var bundled=new GeneralConfig();
        if(pl.lokos.core.events.PackReleasePolicy.needsUpgrade(
                oldUrl,oldSha,bundled.resourcePackUrl(),bundled.resourcePackSha1())){
            oldUrl=bundled.resourcePackUrl();
            oldSha=bundled.resourcePackSha1();
        }
        if(!target.has("resourcePackUrl"))
            target.addProperty("resourcePackUrl",oldUrl);
        if(!target.has("resourcePackSha1"))
            target.addProperty("resourcePackSha1",oldSha);
        if(!target.has("resourcePackVariants")){
            JsonObject variants=new JsonObject();
            ConfigurationSection section=yaml.getConfigurationSection("variants");
            if(section!=null)for(String id:section.getKeys(false)){
                ConfigurationSection variant=section.getConfigurationSection(id);
                if(variant==null)throw new IllegalArgumentException(
                        "Nieprawidłowy wariant paczki: "+id);
                JsonObject entry=new JsonObject();
                entry.addProperty("minProtocol",variant.getInt("min_protocol",-1));
                entry.addProperty("maxProtocol",variant.getInt("max_protocol",-1));
                entry.addProperty("url",variant.getString("url",""));
                entry.addProperty("sha1",variant.getString("sha1",""));
                variants.add(id,entry);
            }
            target.add("resourcePackVariants",variants);
        }
    }
}
