package pl.lokos.core.build;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Sponge schematic NBT (.schem), version 2 writer and version 1/2/3 reader.
 * Block indices are stored in Y-Z-X order (X changes fastest).
 * Block states are imported without depending on WorldEdit. Supplemental
 * NBT for block entities and entities is parsed and counted, but never applied
 * to the world: no spawned mobs, duplicate items or arbitrary NBT commands.
 * Pure Java so the codec can be tested without a running Paper server.
 */
public final class SpongeSchematicCodec {
    // Keep the NBT codec independent of Bukkit; matches BuildPolicy.MAX_SCHEMATIC_BLOCKS.
    public static final int MAX_BLOCKS = 16_777_216;
    public static final int MAX_COMPRESSED_BYTES = 64_000_000;
    private static final int MAX_EXPANDED_BYTES = 128_000_000;
    private static final int MAX_TAG_ELEMENTS = 32_768;
    private SpongeSchematicCodec() {}

    public record Schematic(int width, int height, int length, List<String> blocks,
                            int offsetX, int offsetY, int offsetZ,
                            int skippedBlockEntities,int skippedEntities) {
        public Schematic(int width,int height,int length,List<String> blocks){
            this(width,height,length,blocks,0,0,0,0,0);
        }
        public Schematic(int width,int height,int length,List<String> blocks,
                         int offsetX,int offsetY,int offsetZ){
            this(width,height,length,blocks,offsetX,offsetY,offsetZ,0,0);
        }
        public Schematic {
            if(width>65535||height>65535||length>65535)
                throw new IllegalArgumentException("Wymiar schematu przekracza format Sponge (65535).");
            long count = (long) width * height * length;
            if (width < 1 || height < 1 || length < 1 || count > MAX_BLOCKS)
                throw new IllegalArgumentException("Schemat przekracza limit "+MAX_BLOCKS+" bloków.");
            if (blocks == null || blocks.size() != count)
                throw new IllegalArgumentException("Nieprawidłowa liczba bloków schematu.");
            if(skippedBlockEntities<0||skippedEntities<0)
                throw new IllegalArgumentException("Nieprawidłowe liczniki NBT.");
            blocks = PaletteBlocks.copyOf(blocks);
        }
    }

    public static byte[] write(Schematic schematic, int dataVersion) throws IOException {
        Objects.requireNonNull(schematic);
        if (dataVersion < 0) throw new IllegalArgumentException("Nieprawidłowa wersja danych.");
        if(schematic.width()>65535||schematic.height()>65535||schematic.length()>65535)
            throw new IOException("Wymiar schematu przekracza format Sponge (65535).");
        Map<String,Integer> palette = new LinkedHashMap<>();
        ByteArrayOutputStream indices = new ByteArrayOutputStream();
        for (String block : schematic.blocks()) {
            Integer id = palette.get(block);
            if (id == null) {
                id = palette.size();
                palette.put(block,id);
            }
            int value = id;
            do {
                int part = value & 0x7F;
                value >>>= 7;
                indices.write(value == 0 ? part : part | 0x80);
            } while (value != 0);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeByte(10);
            out.writeUTF("Schematic");
            writeInt(out,"Version",2);
            writeInt(out,"DataVersion",dataVersion);
            writeShort(out,"Width",schematic.width());
            writeShort(out,"Height",schematic.height());
            writeShort(out,"Length",schematic.length());
            writeIntArray(out,"Offset",new int[]{schematic.offsetX(),schematic.offsetY(),schematic.offsetZ()});
            writeInt(out,"PaletteMax",palette.size());
            out.writeByte(10);
            out.writeUTF("Palette");
            for (var entry : palette.entrySet()) writeInt(out,entry.getKey(),entry.getValue());
            out.writeByte(0);
            writeByteArray(out,"BlockData",indices.toByteArray());
            // Explicitly empty. Never duplicate tile inventories, signs or entities.
            out.writeByte(9);
            out.writeUTF("BlockEntities");
            out.writeByte(10);
            out.writeInt(0);
            out.writeByte(9);
            out.writeUTF("Entities");
            out.writeByte(10);
            out.writeInt(0);
            out.writeByte(0);
        }
        if (bytes.size() > MAX_COMPRESSED_BYTES)
            throw new IOException("Skompresowany schemat przekracza limit.");
        return bytes.toByteArray();
    }

    public static Schematic read(byte[] compressed) throws IOException {
        if (compressed == null || compressed.length == 0
                || compressed.length > MAX_COMPRESSED_BYTES)
            throw new IOException("Nieprawidłowy rozmiar pliku .schem.");
        try (DataInputStream input = new DataInputStream(new LimitedInputStream(
                new GZIPInputStream(new ByteArrayInputStream(compressed))))) {
            if (input.readUnsignedByte() != 10)
                throw new IOException("Plik nie jest schematem NBT.");
            input.readUTF(); // Sponge files may name the root "Schematic" or "".
            Map<String,Object> root = compound(input,0);
            if (root.containsKey("Schematic")) root = object(root.get("Schematic"));
            if (input.read() != -1) throw new IOException("Dodatkowe dane po schemacie.");
            int[] offset = root.get("Offset") instanceof int[] found
                    ?found:new int[]{0,0,0};
            if(offset.length!=3)throw new IOException("Schemat ma nieprawidłowy Offset.");
            int version = number(root.get("Version"));
            if (version != 1 && version != 2 && version != 3)
                throw new IOException("Obsługiwane są schematy Sponge v1, v2 i v3 (.schem).");
            int width = dimension(root.get("Width"));
            int height = dimension(root.get("Height"));
            int length = dimension(root.get("Length"));
            long total = (long) width * height * length;
            if (width < 1 || height < 1 || length < 1 || total > MAX_BLOCKS)
                throw new IOException("Schemat ma "+total+" bloków, dozwolone maksymalnie "+MAX_BLOCKS+".");
            Map<String,Object> blocks = version < 3 ? root : object(root.get("Blocks"));
            // Sponge v2 stores BlockEntities at the root; v3 stores them
            // under Blocks. Keep a count for an explicit player warning.
            // NBT is NOT replayed into the world (inventories, UUIDs,
            // commands and arbitrary entity tags must never be duplicated).
            int skippedBlocks=countExtras(blocks.get("BlockEntities"))
                    +countExtras(root.get("TileEntities"))
                    +(blocks==root?0:countExtras(root.get("BlockEntities")));
            int skippedEntities=countExtras(root.get("Entities"));
            Map<String,Object> palette = object(blocks.get("Palette"));
            if (palette.isEmpty() || palette.size() > MAX_BLOCKS)
                throw new IOException("Nieprawidłowa paleta bloków.");
            // Sponge recommends contiguous indices but does not require them.
            int highest=-1;
            for(Object entry:palette.values()){
                int id=number(entry);
                if(id<0||id>1_048_575)throw new IOException("Indeks palety przekracza bezpieczny zakres.");
                highest=Math.max(highest,id);
            }
            String[] byId = new String[highest+1];
            for (var entry : palette.entrySet()) {
                int id = number(entry.getValue());
                if (id < 0 || id >= byId.length || byId[id] != null
                        || entry.getKey().isBlank() || entry.getKey().length() > 512)
                    throw new IOException("Nieprawidłowy indeks palety.");
                byId[id] = entry.getKey();
            }
            Object raw = blocks.get(version < 3 ? "BlockData" : "Data");
            if (!(raw instanceof byte[] data) || data.length > total * 5)
                throw new IOException("Nieprawidłowe dane bloków schematu.");
            int[] output = new int[(int)total];
            int cursor = 0;
            for (int i = 0; i < total; i++) {
                int id = 0, shift = 0, b;
                do {
                    if (cursor >= data.length || shift > 28)
                        throw new IOException("Nieprawidłowe kodowanie VarInt.");
                    b = data[cursor++] & 0xFF;
                    if (shift == 28 && (b & 0xF0) != 0)
                        throw new IOException("VarInt poza zakresem.");
                    id |= (b & 0x7F) << shift;
                    shift += 7;
                } while ((b & 0x80) != 0);
                if (id < 0 || id >= byId.length || byId[id]==null)
                    throw new IOException("Blok odwołuje się do nieistniejącej palety.");
                output[i]=id;
            }
            if (cursor != data.length)
                throw new IOException("Nadmiarowe indeksy bloków.");
            return new Schematic(width,height,length,PaletteBlocks.decoded(byId,output),
                    offset[0],offset[1],offset[2],skippedBlocks,skippedEntities);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Uszkodzony schemat Sponge.",invalid);
        }
    }

    private static int countExtras(Object o) throws IOException {
        if(o==null)return 0;
        if(!(o instanceof List<?> values))
            throw new IOException("Niepoprawna lista encji NBT schematu.");
        for(Object value:values)
            if(!(value instanceof Map<?,?>))
                throw new IOException("Niepoprawny obiekt encji NBT schematu.");
        return values.size();
    }
    private static int number(Object o) throws IOException {
        if (o instanceof Number number) return number.intValue();
        throw new IOException("Brak liczbowego pola schematu.");
    }
    private static int dimension(Object o) throws IOException {
        int value=o instanceof Short s?Short.toUnsignedInt(s):number(o);
        if(value<1||value>65535)throw new IOException("Nieprawidłowy wymiar schematu.");
        return value;
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> object(Object o) throws IOException {
        if (o instanceof Map<?,?> map)
            return (Map<String,Object>)map;
        throw new IOException("Brak struktury NBT schematu.");
    }
    private static Map<String,Object> compound(DataInputStream in,int depth) throws IOException {
        if (depth > 12) throw new IOException("Za głęboko zagnieżdżony NBT.");
        Map<String,Object> values = new HashMap<>();
        int count = 0;
        while (true) {
            int type = in.readUnsignedByte();
            if (type == 0) return values;
            if (++count > MAX_TAG_ELEMENTS) throw new IOException("Za dużo pól NBT.");
            String name = in.readUTF();
            if (name.length() > 512 || values.containsKey(name))
                throw new IOException("Nieprawidłowa nazwa pola NBT.");
            values.put(name,tag(in,type,depth+1));
        }
    }
    private static Object tag(DataInputStream in,int type,int depth) throws IOException {
        if(depth>16)throw new IOException("Za głęboko zagnieżdżony NBT.");
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {
                int n = size(in.readInt(),MAX_EXPANDED_BYTES);
                byte[] bytes = new byte[n];
                in.readFully(bytes);
                yield bytes;
            }
            case 8 -> in.readUTF();
            case 9 -> {
                int childType = in.readUnsignedByte();
                int n = size(in.readInt(),MAX_TAG_ELEMENTS);
                if (childType == 0 && n != 0) throw new IOException("Nieprawidłowa lista NBT.");
                List<Object> result = new ArrayList<>(n);
                for (int i=0; i<n; i++) result.add(tag(in,childType,depth+1));
                yield result;
            }
            case 10 -> compound(in,depth);
            case 11 -> {
                int n = size(in.readInt(),MAX_EXPANDED_BYTES/4);
                int[] values = new int[n];
                for (int i=0; i<n; i++) values[i]=in.readInt();
                yield values;
            }
            case 12 -> {
                int n = size(in.readInt(),MAX_EXPANDED_BYTES/8);
                long[] values = new long[n];
                for (int i=0; i<n; i++) values[i]=in.readLong();
                yield values;
            }
            default -> throw new IOException("Nieznany typ NBT: "+type);
        };
    }
    private static int size(int count,int limit) throws IOException {
        if (count < 0 || count > limit) throw new IOException("Zbyt długie pole NBT.");
        return count;
    }
    private static void writeInt(DataOutputStream out,String name,int value) throws IOException {
        out.writeByte(3);out.writeUTF(name);out.writeInt(value);
    }
    private static void writeShort(DataOutputStream out,String name,int value) throws IOException {
        out.writeByte(2);out.writeUTF(name);out.writeShort(value);
    }
    private static void writeIntArray(DataOutputStream out,String name,int[] values) throws IOException {
        out.writeByte(11);out.writeUTF(name);out.writeInt(values.length);
        for (int value : values) out.writeInt(value);
    }
    private static void writeByteArray(DataOutputStream out,String name,byte[] bytes) throws IOException {
        out.writeByte(7);out.writeUTF(name);out.writeInt(bytes.length);out.write(bytes);
    }
    private static final class LimitedInputStream extends FilterInputStream {
        private int readBytes;
        private LimitedInputStream(InputStream delegate){super(delegate);}
        private void add(int count) throws IOException {
            if(count>0 && (readBytes += count)>MAX_EXPANDED_BYTES)
                throw new IOException("Rozpakowany schemat jest zbyt duży.");
        }
        @Override public int read() throws IOException {
            int value=in.read();if(value!=-1)add(1);return value;
        }
        @Override public int read(byte[] b,int off,int len) throws IOException {
            int n=in.read(b,off,len);add(n);return n;
        }
    }
}
