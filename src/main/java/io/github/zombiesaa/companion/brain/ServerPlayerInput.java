package io.github.zombiesaa.companion.brain;

import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Drives a real {@code ServerPlayer} through the same movement-input fields a
 * client uses, instead of teleporting the bot or relying on a velocity impulse
 * that the server player's travel handler immediately zeroes.
 */
final class ServerPlayerInput {
    private static final Method GET_HANDLE = findGetHandle();
    private static final Field ZZA = findField("zza");
    private static final Field XXA = findField("xxa");
    private static final Field YYA = findField("yya");
    private static final Method SET_JUMPING = findMethod("setJumping", boolean.class);
    private static final Method SET_NO_GRAVITY = findMethod("setNoGravity", boolean.class);
    private static final Method SET_SPEED = findMethod("setSpeed", float.class);
    private static final Method SET_ON_GROUND = findMethod("setOnGround", boolean.class);

    private ServerPlayerInput() {
    }

    static void prepare(final Player player) {
        final Object handle = handle(player);
        if (handle == null) {
            return;
        }
        try {
            if (SET_NO_GRAVITY != null) {
                SET_NO_GRAVITY.invoke(handle, false);
            }
            if (SET_SPEED != null) {
                SET_SPEED.invoke(handle, 0.24f);
            }
            setField(ZZA, handle, 0.0f);
            setField(XXA, handle, 0.0f);
            setField(YYA, handle, 0.0f);
        } catch (final ReflectiveOperationException ignored) {
            // The fallback velocity path remains usable if an internal name changes.
        }
    }

    static void move(final Player player, final float yaw, final boolean jump) {
        final Object handle = handle(player);
        if (handle == null) {
            return;
        }
        try {
            player.setRotation(yaw, 0.0f);
            setField(ZZA, handle, 1.0f);
            setField(XXA, handle, 0.0f);
            setField(YYA, handle, 0.0f);
            if (SET_JUMPING != null) {
                SET_JUMPING.invoke(handle, jump);
            }
        } catch (final ReflectiveOperationException ignored) {
            // Fall through: the caller still has the velocity fallback.
        }
    }

    static void stop(final Player player) {
        final Object handle = handle(player);
        if (handle == null) {
            return;
        }
        try {
            setField(ZZA, handle, 0.0f);
            setField(XXA, handle, 0.0f);
            setField(YYA, handle, 0.0f);
            if (SET_JUMPING != null) {
                SET_JUMPING.invoke(handle, false);
            }
        } catch (final ReflectiveOperationException ignored) {
        }
    }

    static void grounded(final Player player) {
        final Object handle = handle(player);
        if (handle == null) {
            return;
        }
        try {
            if (SET_NO_GRAVITY != null) {
                SET_NO_GRAVITY.invoke(handle, false);
            }
            if (SET_ON_GROUND != null) {
                SET_ON_GROUND.invoke(handle, true);
            }
        } catch (final ReflectiveOperationException ignored) {
        }
    }

    private static Object handle(final Player player) {
        if (player == null || GET_HANDLE == null) {
            return null;
        }
        try {
            return GET_HANDLE.invoke(player);
        } catch (final ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static void setField(final Field field, final Object target, final float value)
            throws IllegalAccessException {
        if (field != null) {
            field.setFloat(target, value);
        }
    }

    private static Method findGetHandle() {
        try {
            return Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer")
                    .getMethod("getHandle");
        } catch (final ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static Field findField(final String name) {
        Class<?> type = null;
        try {
            type = Class.forName("net.minecraft.world.entity.LivingEntity");
        } catch (final ClassNotFoundException ignored) {
            return null;
        }
        while (type != null) {
            try {
                final Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (final NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        return null;
    }

    private static Method findMethod(final String name, final Class<?>... parameters) {
        try {
            final Class<?> type = Class.forName("net.minecraft.world.entity.LivingEntity");
            return type.getMethod(name, parameters);
        } catch (final ReflectiveOperationException ignored) {
            return null;
        }
    }
}
