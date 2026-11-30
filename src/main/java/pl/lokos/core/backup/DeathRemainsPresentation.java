package pl.lokos.core.backup;

import pl.lokos.core.helpers.StyledHologramText;

/** SQL StateFile configuration; old death history and escrow remain untouched. */
public record DeathRemainsPresentation(int searchRadius,String emptyTitle,
                                       String emptySubtitle,String hologram) {
    public DeathRemainsPresentation {
        if(searchRadius<0||searchRadius>16)throw new IllegalArgumentException("Invalid death head search radius");
        for(String template:new String[]{emptyTitle,emptySubtitle,hologram})
            if(template==null||template.isBlank()||template.length()>1000)
                throw new IllegalArgumentException("Invalid death head SQL text");
    }
    public static DeathRemainsPresentation defaults(){
        return new DeathRemainsPresentation(5,
                "<gradient:#ffb269:#ff4358><bold>☠ PUSTE KIESZENIE</bold></gradient>",
                "<gray><nick> nie miał żadnych przedmiotów</gray>",
                "<gradient:#ff6c9b:#ffdf95>☠ <nick> ☠</gradient>"
                +"\n<gold>"+StyledHologramText.smallCaps("POZOSTAŁO")
                +": <time></gold>"
                +"\n<gray>Kliknij, aby zobaczyć przedmioty</gray>");
    }
    public void validate(){new DeathRemainsPresentation(searchRadius,emptyTitle,emptySubtitle,hologram);}
}
