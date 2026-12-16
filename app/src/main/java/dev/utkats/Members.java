package dev.utkats;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Cache by actual loaded class. A host update cannot reuse a stale descriptor. */
final class Members {
    private record Query(String name, List<Class<?>> parameters) {}
    private static final ClassValue<ConcurrentHashMap<Query, Optional<Method>>> CACHE =
            new ClassValue<>() {
                @Override protected ConcurrentHashMap<Query, Optional<Method>> computeValue(Class<?> owner) {
                    return new ConcurrentHashMap<>();
                }
            };

    static Method find(Class<?> owner, String name, Class<?>... args) throws NoSuchMethodException {
        Query key = new Query(name, List.of(args));
        return CACHE.get(owner).computeIfAbsent(key, k -> lookup(owner, name, args))
                .orElseThrow(() -> new NoSuchMethodException(owner.getName()+"."+name+key.parameters()));
    }

    private static Optional<Method> lookup(Class<?> owner, String name, Class<?>[] args) {
        for (Class<?> c=owner; c!=null && !c.getName().startsWith("android."); c=c.getSuperclass()) {
            try {
                Method exact=c.getDeclaredMethod(name,args);
                exact.setAccessible(true);
                return Optional.of(exact);
            } catch (NoSuchMethodException absent) { /* Check compiler-generated suffixes below. */ }
        }
        // R8 can add a numeric suffix. Never hook a method solely by its argument count.
        for (Class<?> c=owner; c!=null && !c.getName().startsWith("android."); c=c.getSuperclass()) {
            Method match=null;
            for (Method candidate : c.getDeclaredMethods()) {
                String n=candidate.getName();
                if (!n.startsWith(name+"$") || !n.substring(name.length()+1).matches("[0-9]+")
                        || Modifier.isStatic(candidate.getModifiers()) || candidate.isBridge()
                        || !java.util.Arrays.equals(args,candidate.getParameterTypes())) continue;
                if (match!=null) return Optional.empty();
                match=candidate;
            }
            if (match!=null) {
                match.setAccessible(true);
                return Optional.of(match);
            }
        }
        return Optional.empty();
    }

    static Method variant(Class<?> owner, String name, Class<?>[]... variants) throws NoSuchMethodException {
        for (var signature:variants) {
            try { return find(owner,name,signature); } catch (NoSuchMethodException ignored) {}
        }
        throw new NoSuchMethodException(owner.getName()+"."+name);
    }
}
