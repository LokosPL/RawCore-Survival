package pl.lokos.core.network.wallet;

import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.plugin.java.JavaPlugin;

public final class ModeRewardDelivery {
    private final JavaPlugin plugin;
    private final NetworkWalletClient client;
    private final NetworkRewards rewards;
    private final BooleanSupplier ready;
    private final Consumer<NetworkRewards.Reward> notify;
    private volatile boolean busy;

    public ModeRewardDelivery(JavaPlugin plugin,NetworkWalletClient client,NetworkRewards rewards,
                              BooleanSupplier ready,Consumer<NetworkRewards.Reward> notify){
        this.plugin=plugin; this.client=client; this.rewards=rewards; this.ready=ready; this.notify=notify;
        plugin.getServer().getScheduler().runTaskTimer(plugin,this::poll,40L,100L);
    }

    private void poll(){
        if(busy||!ready.getAsBoolean())return;
        busy=true;
        client.pendingRewards().thenCompose(batch->{
            CompletableFuture<Void> chain=CompletableFuture.completedFuture(null);
            for(var reward:batch)chain=chain.thenCompose(ignored->deliver(reward));
            return chain;
        }).whenComplete((ignored,problem)->busy=false);
    }

    private CompletableFuture<Void> deliver(NetworkRewards.Reward reward){
        return rewards.deliver(reward,System.currentTimeMillis()).thenCompose(outcome->client.acknowledgeReward(reward.id(),outcome)
                .thenAccept(ack->{
                    if(ack&&outcome==NetworkRewards.Outcome.DELIVERED&&plugin.isEnabled()){
                        plugin.getServer().getScheduler().runTask(plugin,()->notify.accept(reward));
                    }
                }));
    }
}
