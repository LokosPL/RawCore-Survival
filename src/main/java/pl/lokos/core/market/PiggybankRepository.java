package pl.lokos.core.market;

import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.StateFile;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Fail-closed SQL source for the market-fee piggybank. No invented money,
 * no draw may reuse a market sale, no Bukkit access from the database worker.
 */
public final class PiggybankRepository {
    private final DatabaseExecutor database;
    public PiggybankRepository(DatabaseExecutor database){
        this.database=Objects.requireNonNull(database);
    }
    public record Seller(UUID id,long soldItems,long contributedCents){}
    public record Winner(String day,UUID id,String name,long cents,long drawnAt){}
    public record Summary(long lifetimeCents,long availableCents,
                           long marketLifetimeCents,long marketAvailableCents,
                           long coinflipLifetimeCents,long coinflipAvailableCents,
                           List<Seller> sellers,List<Winner> winners){}
    public CompletableFuture<Summary> summary(){
        return database.query(sql->{
            long lifetime=0,available=0;
            try(PreparedStatement p=sql.prepareStatement(
                    "SELECT COALESCE(SUM(fee_cents),0), "+
                    "COALESCE(SUM(CASE WHEN draw_key IS NULL THEN fee_cents ELSE 0 END),0) "+
                    "FROM core_market_treasury");
                ResultSet rs=p.executeQuery()){
                if(rs.next()){lifetime=rs.getLong(1);available=rs.getLong(2);}
            }
            long marketLifetime=lifetime,marketAvailable=available;
            // Preserve pre-cutover liabilities. Bank-funded rounds must NEVER
            // return their losing stakes here: those stakes fund later wins.
            try(PreparedStatement p=sql.prepareStatement(
                    "SELECT COALESCE(SUM(stake_cents),0), "+
                    "COALESCE(SUM(CASE WHEN draw_key IS NULL THEN stake_cents ELSE 0 END),0) "+
                    "FROM core_coinflip_rounds WHERE won=0 AND bank_funded=0");
                ResultSet rs=p.executeQuery()){
                if(rs.next()){
                    lifetime=Math.addExact(lifetime,rs.getLong(1));
                    available=Math.addExact(available,rs.getLong(2));
                }
            }
            long coinflipLifetime=Math.subtractExact(lifetime,marketLifetime);
            long coinflipAvailable=Math.subtractExact(available,marketAvailable);
            List<Seller> sellers=new ArrayList<>();
            // Quantities, not the number of listed offers, determine drawing odds.
            try(PreparedStatement p=sql.prepareStatement(
                    "SELECT t.seller_uuid, COALESCE(SUM(n.items),0), "+
                    "COALESCE(SUM(t.fee_cents),0) "+
                    "FROM core_market_treasury t "+
                    // Every listing deposits exactly once. Historical sale notices
                    // can be missing or duplicated: aggregate BEFORE joining, or
                    // one seller's fee may appear twice (or disappear completely).
                    "LEFT JOIN (SELECT listing_id,MAX(quantity) AS items "+
                    "FROM core_market_sale_notices GROUP BY listing_id) n ON "+
                    (database.dialect().sqlite()
                            ?"n.listing_id=t.listing_id "
                            :"n.listing_id COLLATE utf8mb4_unicode_ci = "+
                             "t.listing_id COLLATE utf8mb4_unicode_ci ")+
                    "GROUP BY t.seller_uuid ORDER BY COALESCE(SUM(n.items),0) DESC");
                ResultSet rs=p.executeQuery()){
                while(rs.next())sellers.add(new Seller(UUID.fromString(rs.getString(1)),
                        rs.getLong(2),rs.getLong(3)));
            }
            List<Winner> winners=new ArrayList<>();
            try(PreparedStatement p=sql.prepareStatement(
                    "SELECT day_key,winner_uuid,winner_name,pool_cents,drawn_at "+
                    "FROM core_piggybank_draws ORDER BY drawn_at DESC LIMIT 8");
                ResultSet rs=p.executeQuery()){
                while(rs.next())winners.add(new Winner(rs.getString(1),
                        UUID.fromString(rs.getString(2)),rs.getString(3),
                        rs.getLong(4),rs.getLong(5)));
            }
            return new Summary(lifetime,available,marketLifetime,marketAvailable,
                    coinflipLifetime,coinflipAvailable,List.copyOf(sellers),
                    List.copyOf(winners));
        });
    }
    /** Draw cutoff fixed BEFORE the read, so later purchases never enter
     * the payout that is already being calculated.
     */
    public CompletableFuture<Long> poolAt(long cutoff){
        return database.query(sql->{
            try(PreparedStatement p=sql.prepareStatement(
                    "SELECT COALESCE(SUM(fee_cents),0) FROM core_market_treasury "+
                    "WHERE draw_key IS NULL AND received_at<=?")){
                p.setLong(1,cutoff);
                long fromMarket;
                try(ResultSet rs=p.executeQuery()){rs.next();fromMarket=rs.getLong(1);}
                try(PreparedStatement another=sql.prepareStatement(
                        "SELECT COALESCE(SUM(stake_cents),0) FROM core_coinflip_rounds "+
                        "WHERE won=0 AND bank_funded=0 AND draw_key IS NULL AND played_at<=?")){
                    another.setLong(1,cutoff);
                    try(ResultSet rs=another.executeQuery()){
                        rs.next();return Math.addExact(fromMarket,rs.getLong(1));
                    }
                }
            }
        });
    }
    public CompletableFuture<Boolean> drawn(String day){
        return database.query(sql->{
            try(PreparedStatement p=sql.prepareStatement(
                    "SELECT 1 FROM core_piggybank_draws WHERE day_key=?")){
                p.setString(1,day);
                try(ResultSet rs=p.executeQuery()){return rs.next();}
            }
        });
    }
    /**
     * Called INSIDE EconomyManager's SQL transaction which credits MONEY.
     * A difference between snapshot and actual unclaimed funds rejects the
     * entire payout including the economy balance mutation.
     */
    public StateFile.SqlChangeHook<EconomyState> payoutHook(
            String day,UUID winner,String winnerName,long amount,long cutoff,int participants){
        Objects.requireNonNull(day);Objects.requireNonNull(winner);
        if(!day.matches("\\d{4}-\\d{2}-\\d{2}")||winnerName==null
                ||winnerName.isBlank()||amount<1||participants<1||cutoff<1)
            throw new IllegalArgumentException("Nieprawidłowe dane losowania.");
        return (sql,before,after)->{
            String query="SELECT fee_cents FROM core_market_treasury "+
                    "WHERE draw_key IS NULL AND received_at<=?"+
                    (database.dialect().sqlite()?"":" FOR UPDATE");
            long pending;
            try(PreparedStatement p=sql.prepareStatement(query)){
                p.setLong(1,cutoff);
                pending=0;
                try(ResultSet rs=p.executeQuery()){
                    while(rs.next())pending=Math.addExact(pending,rs.getLong(1));
                }
            }
            String coinQuery="SELECT stake_cents FROM core_coinflip_rounds "+
                    "WHERE won=0 AND bank_funded=0 AND draw_key IS NULL AND played_at<=?"+
                    (database.dialect().sqlite()?"":" FOR UPDATE");
            try(PreparedStatement p=sql.prepareStatement(coinQuery)){
                p.setLong(1,cutoff);
                try(ResultSet rs=p.executeQuery()){
                    while(rs.next())pending=Math.addExact(pending,rs.getLong(1));
                }
            }
            if(pending!=amount)
                throw new SQLException("Pula skarbonki zmieniła się; wypłata anulowana.");
            try(PreparedStatement p=sql.prepareStatement(
                    "INSERT INTO core_piggybank_draws "+
                    "(day_key,winner_uuid,winner_name,pool_cents,cutoff_at,drawn_at,participants) "+
                    "VALUES(?,?,?,?,?,?,?)")){
                p.setString(1,day);p.setString(2,winner.toString());
                p.setString(3,winnerName);p.setLong(4,amount);p.setLong(5,cutoff);
                p.setLong(6,System.currentTimeMillis());p.setInt(7,participants);
                if(p.executeUpdate()!=1)throw new SQLException("Nie zapisano losowania.");
            }
            try(PreparedStatement p=sql.prepareStatement(
                    "UPDATE core_market_treasury SET draw_key=? "+
                    "WHERE draw_key IS NULL AND received_at<=?")){
                p.setString(1,day);p.setLong(2,cutoff);
                p.executeUpdate();
            }
            try(PreparedStatement p=sql.prepareStatement(
                    "UPDATE core_coinflip_rounds SET draw_key=? "+
                    "WHERE won=0 AND bank_funded=0 AND draw_key IS NULL AND played_at<=?")){
                p.setString(1,day);p.setLong(2,cutoff);p.executeUpdate();
            }
        };
    }
}
