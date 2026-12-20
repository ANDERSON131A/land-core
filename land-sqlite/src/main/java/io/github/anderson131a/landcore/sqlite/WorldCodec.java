package io.github.anderson131a.landcore.sqlite;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.core.NegotiationEngine;
import io.github.anderson131a.landcore.core.PurchaseEngine.*;
import io.github.anderson131a.landcore.core.PurchaseStore.*;
import io.github.anderson131a.landcore.domain.Region;
import java.io.*;
import java.lang.reflect.*;
import java.time.Instant;
import java.util.*;

/** Snapshot v2. Only types reachable from World are permitted; no class loading from data.
 * Record component order and names are part of this version's storage schema. */
final class WorldCodec {
    private static final int V1 = 0x4c430001;
    private static final int MAGIC = 0x4c430002;
    private record LegacyWorld(long revision, Map<ActorId, Long> balances, long treasury,
                               Map<TerritoryId, Territory> territories, List<Grant> grants,
                               Map<Key, Saved> receipts, List<Booking> ledger, List<Event> events,
                               NegotiationEngine.Book negotiations) {
        World upgrade() {
            return new World(revision, balances, treasury, territories, grants, receipts, ledger, events, negotiations);
        }
    }
    private record Field(Type type, Method getter) {}
    // The same record layouts recur across every event and receipt in a snapshot.
    private static final ClassValue<Field[]> FIELDS = new ClassValue<>() {
        @Override protected Field[] computeValue(Class<?> type) {
            return Arrays.stream(type.getRecordComponents()).map(component -> {
                var getter = component.getAccessor();
                getter.setAccessible(true);
                return new Field(component.getGenericType(), getter);
            }).toArray(Field[]::new);
        }
    };

    static byte[] encode(World world) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            write(out, World.class, world);
            return bytes.toByteArray();
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot encode LandCore snapshot", e);
        }
    }

    static World decode(byte[] data) {
        try (var in = new DataInputStream(new ByteArrayInputStream(data))) {
            var world = switch (in.readInt()) {
                case V1 -> ((LegacyWorld) read(in, LegacyWorld.class)).upgrade();
                case MAGIC -> (World) read(in, World.class);
                default -> throw new IOException("Unsupported snapshot version");
            };
            if (world == null || in.available() != 0) throw new IOException("Invalid snapshot length");
            return world;
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException("Invalid LandCore snapshot", e);
        }
    }

    private static void write(DataOutputStream out, Type type, Object value)
            throws IOException, ReflectiveOperationException {
        out.writeBoolean(value != null);
        if (value == null) return;
        if (type instanceof ParameterizedType p) {
            var args = p.getActualTypeArguments();
            if (value instanceof Map<?, ?> map) {
                out.writeInt(map.size());
                for (var entry : map.entrySet()) {
                    write(out, args[0], entry.getKey());
                    write(out, args[1], entry.getValue());
                }
            } else if (value instanceof List<?> list) {
                out.writeInt(list.size());
                for (var item : list) write(out, args[0], item);
            } else throw new IOException("Unknown collection: " + p);
            return;
        }
        Class<?> c = (Class<?>) type;
        if (c.isSealed() && c.isInterface()) {
            var child = Arrays.stream(c.getPermittedSubclasses()).filter(t -> t.isInstance(value))
                    .findFirst().orElseThrow();
            out.writeUTF(child.getSimpleName());
            write(out, child, value);
        } else if (value instanceof Region region) {
            out.writeInt(region.rectangles().size());
            for (var r : region.rectangles()) {
                out.writeLong(r.minX()); out.writeLong(r.minZ());
                out.writeLong(r.maxX()); out.writeLong(r.maxZ());
            }
        } else if (value instanceof Instant t) {
            out.writeLong(t.getEpochSecond()); out.writeInt(t.getNano());
        } else if (value instanceof Long n) out.writeLong(n);
        else if (value instanceof Integer n) out.writeInt(n);
        else if (value instanceof Boolean b) out.writeBoolean(b);
        else if (value instanceof String s) out.writeUTF(s);
        else if (value instanceof Enum<?> e) out.writeUTF(e.name());
        else if (c.isRecord()) {
            for (var field : FIELDS.get(c)) write(out, field.type(), field.getter().invoke(value));
        } else throw new IOException("Unsupported field: " + c);
    }

    private static int count(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > in.available()) throw new IOException("Invalid collection size");
        return n;
    }

    private static Object read(DataInputStream in, Type type)
            throws IOException, ReflectiveOperationException {
        if (!in.readBoolean()) return null;
        if (type instanceof ParameterizedType p) {
            int n = count(in);
            var args = p.getActualTypeArguments();
            if (p.getRawType() == Map.class) {
                var map = new LinkedHashMap<>();
                for (int i = 0; i < n; i++) {
                    if (map.put(read(in, args[0]), read(in, args[1])) != null)
                        throw new IOException("Duplicate key");
                }
                return map;
            }
            if (p.getRawType() != List.class) throw new IOException("Unsupported type " + p);
            var list = new ArrayList<>();
            for (int i = 0; i < n; i++) list.add(read(in, args[0]));
            return list;
        }
        Class<?> c = (Class<?>) type;
        if (c.isSealed() && c.isInterface()) {
            String tag = in.readUTF();
            for (var child : c.getPermittedSubclasses())
                if (child.getSimpleName().equals(tag)) return read(in, child);
            throw new IOException("Unknown operation " + tag);
        }
        if (c == Region.class) {
            var region = Region.empty();
            for (int n = count(in); n > 0; n--)
                region = region.union(Region.rectangle(in.readLong(), in.readLong(), in.readLong(), in.readLong()));
            return region;
        }
        if (c == Instant.class) return Instant.ofEpochSecond(in.readLong(), in.readInt());
        if (c == long.class || c == Long.class) return in.readLong();
        if (c == int.class || c == Integer.class) return in.readInt();
        if (c == boolean.class || c == Boolean.class) return in.readBoolean();
        if (c == String.class) return in.readUTF();
        if (c.isEnum()) {
            String name = in.readUTF();
            for (var e : c.getEnumConstants()) if (((Enum<?>) e).name().equals(name)) return e;
            throw new IOException("Unknown enum " + name);
        }
        if (!c.isRecord()) throw new IOException("Unknown type " + c);
        var fields = c.getRecordComponents();
        var types = new Class<?>[fields.length];
        var values = new Object[fields.length];
        for (int i = 0; i < fields.length; i++) {
            types[i] = fields[i].getType();
            values[i] = read(in, fields[i].getGenericType());
        }
        var ctor = c.getDeclaredConstructor(types);
        ctor.setAccessible(true);
        return ctor.newInstance(values);
    }
}
