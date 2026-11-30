package pl.lokos.core.journey;

/** Receipt and inventory share the player's NBT save; uncertain saves require an audit. */
public final class WorkshopRecoveryPolicy {
    private WorkshopRecoveryPolicy(){}
    public static String state(String operation,String receipt,String uncertain){
        if(operation==null||operation.isBlank())throw new IllegalArgumentException("Operacja.");
        if(operation.equals(uncertain))return "REVIEW";
        return operation.equals(receipt)?"INPUTS":"CANCELLED";
    }
}
