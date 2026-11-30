package pl.lokos.core.events;

import java.util.Locale;

/**
 * Only auto-migrate URLs owned by the Core release process. Never rewrite
 * administrators' own domain, CDN, or resource pack config.
 */
public final class PackReleasePolicy {
    private PackReleasePolicy(){}
    private static final String BASE=
            "https://raw.githubusercontent.com/LokosPL/Core/assets/event-pack-26.3/resourcepack/";
    private static final String LEGACY=BASE+"Core-Events-26.3.zip";
    private static final java.util.regex.Pattern IMMUTABLE=java.util.regex.Pattern.compile(
            java.util.regex.Pattern.quote(BASE)+
                    "releases/Core-Events-26\\.3-[0-9a-f]{40}\\.zip");

    public static boolean managed(String url){
        return url!=null&&(LEGACY.equals(url)||IMMUTABLE.matcher(url).matches());
    }
    public static boolean needsUpgrade(String currentUrl,String currentSha,
                                        String bundledUrl,String bundledSha){
        if(!managed(currentUrl)||!managed(bundledUrl))return false;
        if(bundledSha==null||!bundledSha.matches("[a-f0-9]{40}"))
            throw new IllegalArgumentException("Nieprawidłowy SHA1 wydania Core.");
        return !bundledUrl.equals(currentUrl)||
                !bundledSha.equalsIgnoreCase(currentSha==null?"":currentSha);
    }
}
