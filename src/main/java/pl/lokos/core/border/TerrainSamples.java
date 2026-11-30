package pl.lokos.core.border;

/** A delayed SQL read fills missing samples; it cannot replace a newer live-world capture. */
final class TerrainSamples {
    private TerrainSamples(){}
    static byte[] restore(byte[] saved,byte[] live){
        if(saved.length!=64||live.length!=64)throw new IllegalArgumentException("Atlas tile length");
        byte[] result=saved.clone();for(int i=0;i<64;i++)if(live[i]!=0)result[i]=live[i];return result;
    }
}
