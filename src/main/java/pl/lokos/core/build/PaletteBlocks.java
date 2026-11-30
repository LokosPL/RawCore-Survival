package pl.lokos.core.build;

import java.util.*;

/** Immutable palette + indices, four bytes per voxel instead of per-voxel strings. */
public final class PaletteBlocks extends AbstractList<String> implements RandomAccess {
    private final String[] palette;
    private final int[] indices;
    private PaletteBlocks(String[] palette,int[] indices){this.palette=palette;this.indices=indices;}
    public static PaletteBlocks copyOf(List<String> values){
        if(values instanceof PaletteBlocks compact)return compact;
        Builder builder=new Builder(values.size());
        for(String value:values)builder.add(value);
        return builder.build();
    }
    static PaletteBlocks decoded(String[] palette,int[] indices){
        // Ownership transfers from the codec; neither array escapes this class.
        return new PaletteBlocks(palette,indices);
    }
    @Override public int size(){return indices.length;}
    @Override public String get(int index){return palette[indices[Objects.checkIndex(index,indices.length)]];}
    public static final class Builder {
        private final Map<String,Integer> ids=new LinkedHashMap<>();
        private int[] indices;
        private int cursor;
        public Builder(int count){if(count<0||count>SpongeSchematicCodec.MAX_BLOCKS)throw new IllegalArgumentException();indices=new int[count];}
        public void add(String state){
            if(indices==null||cursor>=indices.length)throw new IllegalStateException("Paleta jest pełna.");
            if(state==null||state.isBlank()||state.length()>512)throw new IllegalArgumentException("Nieprawidłowy stan bloku.");
            indices[cursor++]=ids.computeIfAbsent(state,key->ids.size());
        }
        public PaletteBlocks build(){
            if(indices==null||cursor!=indices.length)throw new IllegalStateException("Niekompletna paleta.");
            var result=new PaletteBlocks(ids.keySet().toArray(String[]::new),indices);
            indices=null;
            return result;
        }
    }
}
