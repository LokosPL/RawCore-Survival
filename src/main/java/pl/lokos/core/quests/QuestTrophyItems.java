package pl.lokos.core.quests;

import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.npc.NpcKind;
import pl.lokos.core.npc.NpcLooks;

import java.util.UUID;

/** Existing owner/patron item keys remain compatible; only complete bundled NPC profiles are assigned. */
public final class QuestTrophyItems {
    static final NamespacedKey OWNER=new NamespacedKey("core","quest_trophy_owner");
    static final NamespacedKey PATRON=new NamespacedKey("core","quest_trophy_patron");
    static final NamespacedKey NONCE=new NamespacedKey("core","quest_trophy_nonce");
    public record Identity(UUID owner,QuestCatalog.Patron patron){}
    private QuestTrophyItems(){}
    public static Identity identity(ItemStack item){
        if(item==null||item.getType()!=Material.PLAYER_HEAD||!item.hasItemMeta())return null;
        var data=item.getItemMeta().getPersistentDataContainer();
        try{
            String owner=data.get(OWNER,PersistentDataType.STRING),kind=data.get(PATRON,PersistentDataType.STRING);
            var patron=QuestCatalog.Patron.parse(kind);return owner==null||patron==null?null:new Identity(UUID.fromString(owner),patron);
        }catch(IllegalArgumentException invalid){return null;}
    }
    public static ItemStack create(QuestCatalog.Patron patron,String name,UUID owner){
        ItemStack item=GuiTheme.button(Material.PLAYER_HEAD,patron.color()+"Trofeum • "+patron.title(),
                "Ukończone wszystkie 50 zleceń.","Własność: "+name,
                "Postaw na działce swojej ekipy.","Twój mini-NPC otworzy zwykłe zlecenia tego patrona.",
                "Jedno aktywne trofeum tego NPC na właściciela.","Po zabraniu wraca do właściciela przez /odbierz.");
        var detail=item.getItemMeta();var lore=new java.util.ArrayList<>(detail.lore());
        lore.addAll(GuiTheme.lore(pl.lokos.core.plots.PlotTrophyScores.POINTS_PER_PATRON+" punktów działki za trofeum każdego innego NPC.","Komplet 6 trofeów: "+pl.lokos.core.plots.PlotTrophyScores.MAX_POINTS+" punktów. Drugie takie samo nic nie dodaje."));
        detail.lore(lore);item.setItemMeta(detail);
        SkullMeta meta=(SkullMeta)item.getItemMeta();
        meta.setPlayerProfile(profile(patron));
        meta.getPersistentDataContainer().set(OWNER,PersistentDataType.STRING,owner.toString());
        meta.getPersistentDataContainer().set(PATRON,PersistentDataType.STRING,patron.id());item.setItemMeta(meta);return item;
    }
    static com.destroystokyo.paper.profile.PlayerProfile profile(QuestCatalog.Patron patron){
        var skin=NpcLooks.skin(NpcKind.parse(patron.id()));
        var profile=Bukkit.createProfile(skin.profileId(),skin.profileName());
        profile.setProperty(new ProfileProperty("textures",skin.texture(),skin.signature()));return profile;
    }
}
