package pl.lokos.core.network.wallet;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.market.MarketService;

/**
 * Purchases made with the "Kup" button in the Discord market forum. The Lobby queues them, this mode buys on behalf
 * of the linked account (online or not) and reports the outcome, which the buyer then sees on Discord.
 */
public final class ModeMarketBuys {
    private final JavaPlugin plugin;
    private final NetworkWalletClient client;
    private final MarketService market;
    private final BooleanSupplier ready;
    private volatile boolean busy;

    public ModeMarketBuys(JavaPlugin plugin,NetworkWalletClient client,MarketService market,BooleanSupplier ready){
        this.plugin=plugin;this.client=client;this.market=market;this.ready=ready;
        plugin.getServer().getScheduler().runTaskTimer(plugin,this::poll,60L,60L);
    }

    private void poll(){
        if(busy||!ready.getAsBoolean())return;
        busy=true;
        client.pendingMarketBuys().thenCompose(batch->{
            CompletableFuture<Void> chain=CompletableFuture.completedFuture(null);
            for(var request:batch)chain=chain.thenCompose(ignored->handle(request));
            return chain;
        }).whenComplete((ignored,problem)->busy=false);
    }

    private CompletableFuture<Void> handle(NetworkWalletClient.MarketBuy request){
        CompletableFuture<NetworkWalletClient.MarketBuyResult> outcome=new CompletableFuture<>();
        try{
            UUID buyer=UUID.fromString(request.buyer());
            UUID offer=UUID.fromString(request.offer());
            if(!plugin.isEnabled()){outcome.complete(new NetworkWalletClient.MarketBuyResult(false,"Serwer się wyłącza. Spróbuj za chwilę."));}
            else plugin.getServer().getScheduler().runTask(plugin,()->{
                try{
                    market.buyRemote(buyer,request.name(),offer).whenComplete((result,error)->outcome.complete(error!=null||result==null
                            ?new NetworkWalletClient.MarketBuyResult(false,"Nie udało się kupić. Spróbuj ponownie.")
                            :new NetworkWalletClient.MarketBuyResult(result.ok(),result.text())));
                }catch(RuntimeException problem){
                    plugin.getLogger().log(Level.WARNING,"Zakup z Discorda: "+request.id(),problem);
                    outcome.complete(new NetworkWalletClient.MarketBuyResult(false,"Nie udało się kupić. Spróbuj ponownie."));
                }
            });
        }catch(IllegalArgumentException invalid){
            outcome.complete(new NetworkWalletClient.MarketBuyResult(false,"Niepoprawna oferta."));
        }
        return outcome.thenCompose(result->client.ackMarketBuy(request.id(),result)).thenAccept(ack->{});
    }
}
