package io.github.zombiesaa.companion.brain;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.util.Vector;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Drives a server-side fake {@code ServerPlayer} using real Minecraft physics
 * ({@code Entity.move(MoverType.SELF, Vec3)}, vanilla gravity, vanilla jump
 * impulse, real AABB collision + 0.6-block step-up, and limb walk animation)
 * instead of per-tick {@code player.teleport(...)} stepping or flight.
 */
public final class ServerPlayerInput {
    private static final double GRAVITY = 0.08;
    private static final double VERTICAL_DRAG = 0.98;
    private static final double JUMP_VELOCITY = 0.42;
    private static final int VANILLA_JUMP_DELAY_TICKS = 10;
    private static final double SPRINT_JUMP_BOOST = 0.15;
    private static final double WALK_SPEED = 0.215;
    private static final double SNEAK_SPEED = WALK_SPEED * 0.30;
    private static final double USING_ITEM_SPEED = WALK_SPEED * 0.2;
    private static final double GROUND_FRICTION = 0.546;
    private static final double AIR_DRAG = 0.91;
    private static final double AIR_CONTROL = 0.022;
    private static final double WATER_GRAVITY = 0.02;
    private static final double WATER_DRAG = 0.80;
    private static final double GROUND_ACCEL = 0.55;
    private static final double AIR_ACCEL = 0.16;

    private record CompanionSkin(String name, String value, String signature) {
    }

    // Hardcoded Mojang-signed texture properties (permanent content-addressed textures.minecraft.net hashes;
    // never affected if the original players later change their skins).
    private static final CompanionSkin[] COMPANION_SKINS = new CompanionSkin[]{
            new CompanionSkin(
                    "TanneBank",
                    "ewogICJ0aW1lc3RhbXAiIDogMTc5ODU0ODI1ODk5MiwKICAicHJvZmlsZUlkIiA6ICJmOTcyYjU5MDZhNjQ0MDdkYWIzYTA0MGRkOTVkYWUwNCIsCiAgInByb2ZpbGVOYW1lIiA6ICJUYW5uZUJhbmsiLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZGQzMDY0N2RlNzFhZWFiZDIxM2NmZWRhZjE1YzMwYWNmZjhhYWYyY2NhNWFlYjY5OTAxZTcwZDFjMTc1ZDIzYSIKICAgIH0KICB9Cn0=",
                    "bMcuXlpRLUIsTsL62kciOvivMLJxsRRuVmTh2NwwDbSc2t01FCsML0Bhh8vd3SWmQssSQk4ANNqohvE1xHpxRVCO5k6fLRUWGy+H5F9D45FPcwH0k1lKvYAkehjzNutOo51eQhX5r861bvahtegqiccfu/TlLryLkuhL7RhHu2tDzW5uO4g/g1NLnrJCel+RdSw4HEGk0G7YB7RNeUcY4ERhzbiOCA4CEfwNxAlYkBnzkWMbbtX+DfXBqxl17TRF4lt2YlFCFqJVHLC8JI6fvKwFgt/B7zNhwMoZDcdEbM98Dvt5hMA/5jZUDMq33kRpG3T/wh9KSUcJZOhPQW0FrFg7X2u9ZomsivA5ZjRKiG1PVrZGGxmGr/EIg4njaIVMKpvnAM+9NSTMR19/uQXyoxiGAWo+m8Uv5OrQ9HI6FoQ0410h8q6Zo/GJcUQjCVU69zlid2kn9qLFSBwqMQjELyCPkBEjmBnm22UcKi22ayufn6DLAtD1baXHV9L8BIeRxoKuYD85gWl9vsXJVZSPt+MX1+PDQrP6ZU8f3Bf4jiIgW0ZUXBXWtTwAB8C31ZLYpIfOourNHKACl2lGZVBMt9ACURHB4ayRCBlUHwVKQ8EK4MMq0kvjPERoA4fXzo+1JDKGniJhzYvP/56BZGr6WTmdL110cye/l0SI/gO5UsE="
            ),
            new CompanionSkin(
                    "sunglasses9",
                    "ewogICJ0aW1lc3RhbXAiIDogMTc5ODU0ODI1OTYyNSwKICAicHJvZmlsZUlkIiA6ICIyZWZhNjdiZWEwNGU0NjdjYmZkMjUzNjA2MWI3YmQwYiIsCiAgInByb2ZpbGVOYW1lIiA6ICJzdW5nbGFzc2VzOSIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS85YTdkYmYxNDc2NTIzZTdmZTQ5NmM0ZDYwYTY5NzJhMzYzNDNmZDc1ZDM1ZGI4Y2MzYmM3ZmJkMWMxNjNiODVjIiwKICAgICAgIm1ldGFkYXRhIiA6IHsKICAgICAgICAibW9kZWwiIDogInNsaW0iCiAgICAgIH0KICAgIH0KICB9Cn0=",
                    "plSpVZz7yQFgJmLqPvymtyQH4gQkNIj87gsSamhAQuuhzqe+j/t4P/TLuQTqYSxSdRhFaNFkbrjixJUzo3m7cmze9MkZKpZQlvrOAXPEC7Dq3/Bds+W3OYk1jOtp+cHF2IQYC3tzixxVcNq0tNsea5+55uxscZ2ucV0afyKqJInhHov4MiTyFHxTD/i4hKc61jmgQzdOc2DjrZu5VZub/QfxiUl8xX303fFXMRugn6Hyc2fKhdgpYFhT+OuDo72vMX9Esb7nezuIPA9fL+1zD3IfUWepf5Q4KWjuimeJAMxQmlNubAs8QZrMdpfsBGYm5IUrx+XXiKufY5wHAdk+4JlL2NOHs1OqaIdray5fuGn/w//Jc8PhvyzHwVmgoKXMgTVdt4vTMLQ7ibFf+kmPnRetbE/gP952ZE9KnU4nFByFpNS/QMjEbAjyHKZQWOOMKjfPZoi4bqGi0fJICmg+jh8SyA3AbaInL4Y/ZpO50grV5XYQL5Ir5FEk65xWLauQTCwYhWeBHOwOliQww6E548qYokhsXNbR8SbijCJi7+9u6E0RYeu22ObmN8JxAqkQEggWWtlydI/nU8TctEf5tD8fgHRXY/lwKEXPCw0Aysiw/gDbOgQ9Yyras1J5WIZjJcll9OWg0c6EpeW2dy0i4vkV1Up7TKtmvJG/Qc4hQEI="
            ),
            new CompanionSkin(
                    "moi_siostrzency",
                    "ewogICJ0aW1lc3RhbXAiIDogMTc5ODU0ODI2MDMwMiwKICAicHJvZmlsZUlkIiA6ICIzNzRmNmY0ZTdhNzI0MzhmODRiZjlmNjFiZmMyMTZkNSIsCiAgInByb2ZpbGVOYW1lIiA6ICJtb2lfc2lvc3RyemVuY3kiLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZTYwYTMxOGVkYTMwMTczZWFiMDExNTEyNTcwNzE2NjVkNmVmNmY1MzVmYjNlNmU3N2IyNmJkN2M4Mjc3ZWE2OCIKICAgIH0KICB9Cn0=",
                    "Bk/yRbQJnOsEvaffoynCP9xjPUT7vQFh5efkzkFdHOuWmTtXfYB/bZrRiSoH2wEgne0TZHuPOBZ+Aa/PMjXAMT9Bs9X68eA78s+sH5Ec7fjVjnGBHC6QgmZH/lixyxZhcKpatk3iNWgECEpNe+TuWFxXN09seUb5SMEjJvZPP0xtbnrL3csbkzR2p23u5Iy8MuqiYtzmgnaRja3b4hAkLjMSg4FMl1KKAhaxPXej4+KHREP3kXlcT+EqYyF6H3t5Ap58krgwBy15TN5ajti+nY+A/j3dLUKUbcRhNbbOtSrYlqJImGF4tYV52UY8PR1i4ALNE7MUOaIeTLo3G2lRQoyCHGcCggouX3kCS1hxAGSu+WkAvPxWlij5TOgSnQp+aqhgLJCltH8WOiVyygtZMS6EBJ1WeR5k3vZlYxrPfRfrJjS13GEIs3G3K/RCUJiThVcgeHC/wBpR2+mFRauNznL8J/+2IXsoFTw+QCveJMkL+kCx+SCMXDUhcI7yk3WEqFcDzGeG5TvWAhp9nJsMJhcBUBwkiowXy4CR4++EPVt3vg9xQ0FJHAK/PoKzZHJF90aTx7Heg9wJzNVOysDdhZxc/MMlx2tSOQ9xljXMgU4gxGdv+oy+EccQxzSjNzaRj/e5G7CJP68fghcUAJMRUPOcdPvZ0OL88omhiABjm0s="
            )
    };

    static int companionSkinCount() {
        return COMPANION_SKINS.length;
    }

    // Official Mojang-signed classic wide-arm Steve skin (fallback)
    private static final String CLASSIC_STEVE_TEXTURE_VALUE =
            "ewogICJ0aW1lc3RhbXAiIDogMTc5ODM1ODM4OTAzNSwKICAicHJvZmlsZUlkIiA6ICI4NjY3YmE3MWI4NWE0MDA0YWY1NDQ1N2E5NzM0ZWVkNyIs"
                    + "CiAgInByb2ZpbGVOYW1lIiA6ICJTdGV2ZSIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lO"
                    + "IiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS82MGE1YmQwMTZiM2M5YTFiOTI3MmU0OTI5"
                    + "ZTMwODI3YTY3YmU0ZWJiMjE5MDE3YWRiYmM0YTRkMjJlYmQ1YjEiCiAgICB9LAogICAgIkNBUEUiIDogewogICAgICAidXJsIiA6ICJodHRwOi8v"
                    + "dGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzk1M2NhYzhiNzc5ZmU0MTM4M2U2NzVlZTJiODYwNzFhNzE2NThmMjE4MGY1NmZiY2U4YWEz"
                    + "MTVlYTcwZTJlZDYiCiAgICB9CiAgfQp9";
    private static final String CLASSIC_STEVE_TEXTURE_SIGNATURE =
            "QizdndRwwRPp73DG+Nxt8e77OcR++f+vQ326Pw6SZzOg9kQQDDN8N5eLrbV+7Gre7FnlOYu2FjtqwhHuczYrUDB8qQpK2vqZnDKzQZ9DoLHPjdNOQ"
                    + "wxcttsVvK862g3+BxUdGmloqJudGuyTzXOv3IrFSN9LourDpnyDwWMKXy8biPMuhNe+MOQ/rJT9GZuDinIf80yI/UHa3HDHb6ZZXh8iyXvJB7lEY"
                    + "LXtMT2K8iKkBINfNSg6NJrq3HihZ1wtuxuJrxulcmg+FwmuLtzrs69xgSGwrT+YBQD0Ar6T6h97uc1hpC9zeYuwzIAaPdIixyWN7i7o9swed2OZL"
                    + "sJ22Uvo6XqTXFFjhprzOiKR8hkBE9NjUDHhzuMAStrrgVUnRoVfYB7riba2hTgOQDcweEgnPCxuJkvGjksmlQA3bWtUUoE5O2YIncw7RMqwjsJMA"
                    + "8FG4m+ZJXiFpfDS5BYaXYDBySoKyk6NzQ5ZDeSNInbgkfsCRO8PlxE04zwLCTt2VcPbr4ook2dryp7X5kaKzV5w60waYY6yf+/xSE4/1ETewslTY"
                    + "rDj1hTNTXLX40N60DzOnE8A0RX85ppRlXhCdfsmENrw47gBso0v8zu3pM7fFJ/T/62ew7GOQH3hrLraNcUo7OfZ7amwAHMUWoJ+Y3Bd8jQmr0baux"
                    + "C4D8fm+yA=";

    private static final Map<UUID, Integer> NO_JUMP_DELAY = new HashMap<>();

    private static final Method GET_HANDLE = findMethod("org.bukkit.craftbukkit.entity.CraftPlayer", "getHandle");
    private static final Class<?> VEC3_CLASS = findClass("net.minecraft.world.phys.Vec3");
    private static final Constructor<?> VEC3_CTOR = findConstructor(VEC3_CLASS, double.class, double.class, double.class);
    private static final Field VEC3_X = findField(VEC3_CLASS, "x");
    private static final Field VEC3_Y = findField(VEC3_CLASS, "y");
    private static final Field VEC3_Z = findField(VEC3_CLASS, "z");

    private static final Class<?> MOVER_TYPE_CLASS = findClass("net.minecraft.world.entity.MoverType");
    private static final Object MOVER_SELF = findEnumConstant(MOVER_TYPE_CLASS, "SELF");

    private static final Class<?> ENTITY_CLASS = findClass("net.minecraft.world.entity.Entity");
    private static final Class<?> LIVING_CLASS = findClass("net.minecraft.world.entity.LivingEntity");
    private static final Class<?> AVATAR_CLASS = findClass("net.minecraft.world.entity.Avatar");
    private static final Class<?> PLAYER_CLASS = findClass("net.minecraft.world.entity.player.Player");
    private static final Class<?> DATA_ACCESSOR_CLASS = findClass("net.minecraft.network.syncher.EntityDataAccessor");
    private static final Class<?> SYNCHED_ENTITY_DATA_CLASS = findClass("net.minecraft.network.syncher.SynchedEntityData");
    private static final Method GET_ENTITY_DATA = findMethod(ENTITY_CLASS, "getEntityData");
    private static final Method ENTITY_DATA_SET = findMethod(SYNCHED_ENTITY_DATA_CLASS, "set", DATA_ACCESSOR_CLASS, Object.class);
    private static final Object PLAYER_MODE_CUSTOMISATION_ACCESSOR = findStaticFieldValue(
            AVATAR_CLASS, PLAYER_CLASS, "DATA_PLAYER_MODE_CUSTOMISATION");

    private static final Method MOVE = findMethod(ENTITY_CLASS, "move", MOVER_TYPE_CLASS, VEC3_CLASS);
    private static final Method GET_DELTA = findMethod(ENTITY_CLASS, "getDeltaMovement");
    private static final Method SET_DELTA = findMethod(ENTITY_CLASS, "setDeltaMovement", double.class, double.class, double.class);
    private static final Method ON_GROUND = findMethod(ENTITY_CLASS, "onGround");
    private static final Method IS_IN_WATER = findMethod(ENTITY_CLASS, "isInWater");
    private static final Method SET_NO_GRAVITY = findMethod(ENTITY_CLASS, "setNoGravity", boolean.class);
    private static final Method SET_Y_HEAD_ROT = findMethod(ENTITY_CLASS, "setYHeadRot", float.class);
    private static final Method SET_Y_BODY_ROT = findMethod(ENTITY_CLASS, "setYBodyRot", float.class);
    private static final Method CALC_ANIM = findMethod(LIVING_CLASS, "calculateEntityAnimation", boolean.class);
    private static final Method DETECT_EQUIPMENT = findMethod(LIVING_CLASS, "detectEquipmentUpdates");
    private static final Method TICK_EFFECTS = findMethod(LIVING_CLASS, "tickEffects");
    private static final Method GET_ABILITIES = findMethod(PLAYER_CLASS, "getAbilities");
    private static final Class<?> SERVER_PLAYER_CLASS = findClass("net.minecraft.server.level.ServerPlayer");
    private static final Class<?> GAME_PACKET_LISTENER_CLASS = findClass("net.minecraft.server.network.ServerGamePacketListenerImpl");
    private static final Method IS_CHANGING_DIMENSION = findMethod(SERVER_PLAYER_CLASS, "isChangingDimension");
    private static final Method HAS_CHANGED_DIMENSION = findMethod(SERVER_PLAYER_CLASS, "hasChangedDimension");
    private static final Field SERVER_PLAYER_CONNECTION = findField(SERVER_PLAYER_CLASS, "connection");
    private static final Method HAS_CLIENT_LOADED = findMethod(GAME_PACKET_LISTENER_CLASS, "hasClientLoaded");
    private static final Method MARK_CLIENT_LOADED = findMethod(GAME_PACKET_LISTENER_CLASS, "markClientLoaded");
    private static final Field SERVER_PLAYER_LANGUAGE = findField(SERVER_PLAYER_CLASS, "language");
    private static final Field SERVER_PLAYER_ADVENTURE_LOCALE = findField(SERVER_PLAYER_CLASS, "adventure$locale");

    private static final Field HORIZONTAL_COLLISION = findField(ENTITY_CLASS, "horizontalCollision");
    private static final Field VERTICAL_COLLISION = findField(ENTITY_CLASS, "verticalCollision");
    private static final Field ZZA = findField(LIVING_CLASS, "zza");
    private static final Field XXA = findField(LIVING_CLASS, "xxa");
    private static final Field YYA = findField(LIVING_CLASS, "yya");

    private static final Field ABILITY_MAYFLY = findField(findClass("net.minecraft.world.entity.player.Abilities"), "mayfly");
    private static final Field ABILITY_FLYING = findField(findClass("net.minecraft.world.entity.player.Abilities"), "flying");
    private static final Field ABILITY_INVULNERABLE = findField(findClass("net.minecraft.world.entity.player.Abilities"), "invulnerable");

    private static volatile boolean loggedFallback;

    record PhysicsResult(boolean onGround, boolean horizontalCollision, double movedX, double movedZ) {
        static final PhysicsResult NONE = new PhysicsResult(true, false, 0.0, 0.0);
    }

    private ServerPlayerInput() {
    }

    static boolean isNmsPhysicsAvailable() {
        return GET_HANDLE != null && MOVE != null && VEC3_CTOR != null
                && MOVER_SELF != null && GET_DELTA != null && SET_DELTA != null;
    }

    /** Ensures gravity is enabled and flight is completely disabled on the fake player. */
    static void prepare(final Player player) {
        if (player == null) {
            return;
        }
        if (player.getAllowFlight()) {
            player.setAllowFlight(false);
        }
        if (player.isFlying()) {
            player.setFlying(false);
        }
        if (!player.hasGravity()) {
            player.setGravity(true);
        }
        final Object handle = handle(player);
        if (handle == null) {
            return;
        }
        try {
            if (SET_NO_GRAVITY != null) {
                SET_NO_GRAVITY.invoke(handle, false);
            }
            disableFlightAbilities(handle);
            clearCrossDimensionInvulnerability(handle);
            setFloatField(ZZA, handle, 0.0f);
            setFloatField(XXA, handle, 0.0f);
            setFloatField(YYA, handle, 0.0f);
        } catch (final ReflectiveOperationException ignored) {
        }
    }

    /**
     * Advances one physics tick for a fake {@code ServerPlayer} using real
     * Minecraft collision, gravity, jumping, and limb animation. Never calls
     * {@code teleport}.
     */
    static PhysicsResult stepPhysics(final Player player, final double desiredVx,
                                     final double desiredVz, final boolean wantJump,
                                     final boolean sprinting, final float bodyYaw,
                                     final boolean updateRotation) {
        if (player == null || !player.isOnline()) {
            return PhysicsResult.NONE;
        }
        prepare(player);

        final Object handle = handle(player);
        if (handle == null || !isNmsPhysicsAvailable()) {
            if (!loggedFallback) {
                loggedFallback = true;
                Bukkit.getLogger().warning("[ZombiesAACompanion] NMS Entity.move unavailable; falling back to Bukkit velocity");
            }
            return fallbackVelocityStep(player, desiredVx, desiredVz, wantJump, sprinting, bodyYaw, updateRotation);
        }

        try {
            final double beforeX = player.getLocation().getX();
            final double beforeZ = player.getLocation().getZ();

            final Object delta = GET_DELTA.invoke(handle);
            double vx = getDoubleField(VEC3_X, delta);
            double vy = getDoubleField(VEC3_Y, delta);
            double vz = getDoubleField(VEC3_Z, delta);

            final boolean onGround = ON_GROUND != null && Boolean.TRUE.equals(ON_GROUND.invoke(handle));
            final boolean inWater = IS_IN_WATER != null && Boolean.TRUE.equals(IS_IN_WATER.invoke(handle));
            final boolean usingItem = player.isHandRaised() || player.isBlocking();
            final boolean sneaking = player.isSneaking();
            syncSneakPose(player);

            final UUID playerId = player.getUniqueId();
            int jumpDelay = NO_JUMP_DELAY.getOrDefault(playerId, 0);
            if (jumpDelay > 0) {
                jumpDelay--;
            }

            // Vanilla forward-only sprint enforcement (no OmniSprint / sideways or backwards sprinting,
            // and never sprinting while blocking/using an item or sneaking):
            final double rawDesiredLen = Math.hypot(desiredVx, desiredVz);
            final float effectiveYaw = updateRotation ? bodyYaw : player.getLocation().getYaw();
            final double yawRad = Math.toRadians(effectiveYaw);
            final double faceX = -Math.sin(yawRad);
            final double faceZ = Math.cos(yawRad);
            final double facingMoveDot = rawDesiredLen > 0.001
                    ? (desiredVx * faceX + desiredVz * faceZ) / rawDesiredLen : 0.0;
            final boolean canSprint = sprinting && !usingItem && !sneaking && facingMoveDot >= 0.78;
            double effDesiredVx = desiredVx;
            double effDesiredVz = desiredVz;
            double desiredLen = rawDesiredLen;
            // Cap speed strictly to vanilla walk (~0.215 b/t), sneak (0.3x = ~0.065 b/t), or item-use (0.2x = ~0.043 b/t)
            final double maxAllowedSpeed = usingItem ? USING_ITEM_SPEED
                    : (sneaking ? SNEAK_SPEED : (canSprint ? 0.285 : WALK_SPEED));
            if (desiredLen > maxAllowedSpeed) {
                final double scale = maxAllowedSpeed / desiredLen;
                effDesiredVx *= scale;
                effDesiredVz *= scale;
                desiredLen = maxAllowedSpeed;
            }

            // Preserve knockback impulses when recently damaged instead of snapping velocity
            final boolean knockedBack = player.getNoDamageTicks() > 12;
            final double curLen = Math.hypot(vx, vz);
            if (!onGround && !inWater && !knockedBack && !usingItem && !sneaking && canSprint && desiredLen > 0.05 && curLen > desiredLen * 0.95) {
                // Authentic vanilla midair forward sprint-jump glide: carry horizontal momentum with 0.91 drag
                final double forwardDot = (vx * effDesiredVx + vz * effDesiredVz) / (curLen * desiredLen);
                if (forwardDot > 0.65) {
                    vx = vx * AIR_DRAG + (effDesiredVx / desiredLen) * AIR_CONTROL;
                    vz = vz * AIR_DRAG + (effDesiredVz / desiredLen) * AIR_CONTROL;
                } else {
                    vx += (effDesiredVx - vx) * AIR_ACCEL;
                    vz += (effDesiredVz - vz) * AIR_ACCEL;
                }
            } else {
                final double blend = knockedBack ? 0.10 : (onGround ? GROUND_ACCEL : AIR_ACCEL);
                vx += (effDesiredVx - vx) * blend;
                vz += (effDesiredVz - vz) * blend;
                if ((usingItem || sneaking) && onGround && !knockedBack) {
                    final double slowCap = usingItem ? USING_ITEM_SPEED : SNEAK_SPEED;
                    final double postLen = Math.hypot(vx, vz);
                    if (postLen > slowCap) {
                        final double clamp = slowCap / postLen;
                        vx *= clamp;
                        vz *= clamp;
                    }
                }
            }

            if (Math.abs(vx) < 0.002 && Math.abs(effDesiredVx) < 0.001) {
                vx = 0.0;
            }
            if (Math.abs(vz) < 0.002 && Math.abs(effDesiredVz) < 0.001) {
                vz = 0.0;
            }

            boolean jumped = false;
            if (wantJump) {
                if (onGround && jumpDelay == 0) {
                    vy = JUMP_VELOCITY;
                    jumpDelay = VANILLA_JUMP_DELAY_TICKS;
                    jumped = true;
                    // Authentic vanilla LivingEntity.jumpFromGround() forward-only sprint-jump boost
                    if (canSprint && !knockedBack && desiredLen > 0.10) {
                        vx += (effDesiredVx / desiredLen) * SPRINT_JUMP_BOOST;
                        vz += (effDesiredVz / desiredLen) * SPRINT_JUMP_BOOST;
                    }
                } else if (inWater) {
                    vy = Math.max(vy, 0.22);
                }
            }

            if (jumpDelay > 0) {
                NO_JUMP_DELAY.put(playerId, jumpDelay);
            } else {
                NO_JUMP_DELAY.remove(playerId);
            }

            // Ensure non-jumping grounded bots pass a slight downward vy so Entity.move keeps onGround=true
            if (onGround && !jumped && !inWater && vy >= 0.0) {
                vy = -GRAVITY * VERTICAL_DRAG;
            }

            // Vanilla LivingEntity.travelInAir() executes Entity.move() FIRST, then applies gravity & drag!
            final Object moveVec = VEC3_CTOR.newInstance(vx, vy, vz);
            MOVE.invoke(handle, MOVER_SELF, moveVec);

            final boolean nowOnGround = ON_GROUND != null && Boolean.TRUE.equals(ON_GROUND.invoke(handle));
            final boolean horizColl = HORIZONTAL_COLLISION != null && HORIZONTAL_COLLISION.getBoolean(handle);
            final boolean vertColl = VERTICAL_COLLISION != null && VERTICAL_COLLISION.getBoolean(handle);

            if (vertColl || (nowOnGround && vy < 0.0)) {
                vy = 0.0;
            }
            if (horizColl) {
                vx *= 0.25;
                vz *= 0.25;
            }

            // Post-move gravity and drag (exact vanilla order -> 1.252-block jump height, 12-tick airtime)
            if (inWater) {
                vx *= WATER_DRAG;
                vz *= WATER_DRAG;
                vy = (vy - WATER_GRAVITY) * WATER_DRAG;
            } else {
                vy = (vy - GRAVITY) * VERTICAL_DRAG;
                if (vy < -3.92) {
                    vy = -3.92;
                }
                if (nowOnGround && !onGround) {
                    // Vanilla landing ground friction so consecutive jumps never stack bhop momentum
                    vx *= GROUND_FRICTION;
                    vz *= GROUND_FRICTION;
                }
            }

            SET_DELTA.invoke(handle, vx, vy, vz);
            player.setSprinting(canSprint);

            if (updateRotation) {
                // Smoothly level pitch back toward 0° while sprinting so bots don't run staring at the sky/floor
                float nextPitch = player.getLocation().getPitch();
                if (canSprint && Math.abs(nextPitch) > 1.0f) {
                    nextPitch = Math.abs(nextPitch) <= 12.0f ? 0.0f : nextPitch * 0.65f;
                }
                player.setRotation(bodyYaw, nextPitch);
                if (SET_Y_BODY_ROT != null) {
                    SET_Y_BODY_ROT.invoke(handle, bodyYaw);
                }
                if (SET_Y_HEAD_ROT != null) {
                    SET_Y_HEAD_ROT.invoke(handle, bodyYaw);
                }
            }

            // Update limb swing animation so observers see natural walking legs
            if (CALC_ANIM != null) {
                CALC_ANIM.invoke(handle, false);
            }
            // Keep armor / main-hand equipment synced to nearby players every tick (no delayed visual refresh!)
            if (DETECT_EQUIPMENT != null) {
                DETECT_EQUIPMENT.invoke(handle);
            }
            // Advance timed potion effects (e.g. 4s post-revive Speed II) so they expire & clear particles normally!
            tickTimedPotionEffects(player, handle);

            final double movedX = player.getLocation().getX() - beforeX;
            final double movedZ = player.getLocation().getZ() - beforeZ;
            return new PhysicsResult(nowOnGround, horizColl, movedX, movedZ);
        } catch (final ReflectiveOperationException error) {
            return fallbackVelocityStep(player, desiredVx, desiredVz, wantJump, sprinting, bodyYaw, updateRotation);
        }
    }

    /**
     * Advances active timed potion effects on a fake {@code ServerPlayer} so buffs like
     * the 4s post-revive Speed II expire on schedule and clear their particle effects
     * instead of lingering forever.
     */
    private static void tickTimedPotionEffects(final Player player, final Object handle) {
        if (player == null || player.getActivePotionEffects().isEmpty()) {
            return;
        }
        if (handle != null && TICK_EFFECTS != null) {
            try {
                TICK_EFFECTS.invoke(handle);
                return;
            } catch (final ReflectiveOperationException ignored) {
            }
        }
        // Pure Bukkit fallback if NMS tickEffects is unavailable
        for (final org.bukkit.potion.PotionEffect effect : java.util.List.copyOf(player.getActivePotionEffects())) {
            if (effect.isInfinite()) {
                continue;
            }
            final int nextDuration = effect.getDuration() - 1;
            if (nextDuration <= 0) {
                player.removePotionEffect(effect.getType());
            } else {
                player.addPotionEffect(new org.bukkit.potion.PotionEffect(
                        effect.getType(), nextDuration, effect.getAmplifier(),
                        effect.isAmbient(), effect.hasParticles(), effect.hasIcon()), true);
            }
        }
    }

    /** Decelerates horizontally while keeping gravity active (no mid-air freeze). */
    static void brakePhysics(final Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        stepPhysics(player, 0.0, 0.0, false, false, player.getLocation().getYaw(), false);
    }

    /**
     * Forces immediate NMS equipment-change broadcast (armor slots + main/off hand)
     * so nearby players see newly purchased armor or weapons on the exact same tick.
     */
    public static void syncEquipment(final Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        final Object handle = handle(player);
        if (handle != null && DETECT_EQUIPMENT != null) {
            try {
                DETECT_EQUIPMENT.invoke(handle);
            } catch (final ReflectiveOperationException ignored) {
            }
        }
    }

    /**
     * Forces NMS equipment-change detection so nearby players immediately see
     * the companion's switched main-hand weapon instead of an empty hand.
     */
    static void syncHeldItem(final Player player, final int slot) {
        if (player == null || !player.isOnline() || slot < 0 || slot > 8) {
            return;
        }
        if (player.getInventory().getHeldItemSlot() != slot) {
            player.getInventory().setHeldItemSlot(slot);
        }
        syncEquipment(player);
    }

    /**
     * Copies the squad owner's client locale (e.g. {@code zh_cn}) onto the fake
     * {@code ServerPlayer} so shared Power-Up and Revive holograms spawned near
     * or on the companion render in the human player's language.
     */
    /** Applies one of the hardcoded Mojang-signed companion skins (TanneBank / sunglasses9 / moi_siostrzency). */
    static void applyCompanionSkin(final Player player, final int skinIndex) {
        if (player == null || !player.isOnline()) {
            return;
        }
        final CompanionSkin skin = COMPANION_SKINS[Math.floorMod(skinIndex, COMPANION_SKINS.length)];
        try {
            final PlayerProfile profile = player.getPlayerProfile();
            profile.setProperty(new ProfileProperty("textures", skin.value(), skin.signature()));
            player.setPlayerProfile(profile);
        } catch (final Throwable ignored) {
        }
        enableAllSkinOverlayLayers(player);
    }

    /**
     * Enables all 7 outer skin layers (0x7F = cape, jacket, left/right sleeves, left/right pants, hat)
     * on a fake ServerPlayer whose ClientInformation bitmask defaults to 0x00.
     */
    private static void enableAllSkinOverlayLayers(final Player player) {
        if (player == null || GET_ENTITY_DATA == null || ENTITY_DATA_SET == null
                || PLAYER_MODE_CUSTOMISATION_ACCESSOR == null) {
            return;
        }
        final Object handle = handle(player);
        if (handle == null) {
            return;
        }
        try {
            final Object entityData = GET_ENTITY_DATA.invoke(handle);
            if (entityData != null) {
                ENTITY_DATA_SET.invoke(entityData, PLAYER_MODE_CUSTOMISATION_ACCESSOR, (byte) 0x7F);
            }
        } catch (final Throwable ignored) {
        }
    }

    /** Applies the official Mojang-signed classic wide-arm Steve skin to a companion player. */
    static void applyClassicSteveSkin(final Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        try {
            final PlayerProfile profile = player.getPlayerProfile();
            profile.setProperty(new ProfileProperty("textures",
                    CLASSIC_STEVE_TEXTURE_VALUE, CLASSIC_STEVE_TEXTURE_SIGNATURE));
            player.setPlayerProfile(profile);
        } catch (final Throwable ignored) {
        }
        enableAllSkinOverlayLayers(player);
    }

    static void syncLocale(final Player bot, final Player reference) {
        if (bot == null) {
            return;
        }
        final Object handle = handle(bot);
        if (handle == null) {
            return;
        }
        final java.util.Locale targetLocale = reference != null
                ? reference.locale()
                : java.util.Locale.SIMPLIFIED_CHINESE;
        final String targetLang = targetLocale.toString().toLowerCase(java.util.Locale.ROOT);
        try {
            if (SERVER_PLAYER_LANGUAGE != null) {
                final Object current = SERVER_PLAYER_LANGUAGE.get(handle);
                if (!targetLang.equals(current)) {
                    SERVER_PLAYER_LANGUAGE.set(handle, targetLang);
                }
            }
            if (SERVER_PLAYER_ADVENTURE_LOCALE != null) {
                final Object currentLoc = SERVER_PLAYER_ADVENTURE_LOCALE.get(handle);
                if (!targetLocale.equals(currentLoc)) {
                    SERVER_PLAYER_ADVENTURE_LOCALE.set(handle, targetLocale);
                }
            }
        } catch (final ReflectiveOperationException ignored) {
        }
    }

    /** Updates head/body yaw cleanly for idle glance scanning. */
    static void syncLook(final Player player, final float yaw, final float pitch) {
        if (player == null || !player.isOnline()) {
            return;
        }
        player.setRotation(yaw, pitch);
        final Object handle = handle(player);
        if (handle != null) {
            try {
                if (SET_Y_HEAD_ROT != null) {
                    SET_Y_HEAD_ROT.invoke(handle, yaw);
                }
                if (SET_Y_BODY_ROT != null) {
                    SET_Y_BODY_ROT.invoke(handle, yaw);
                }
            } catch (final ReflectiveOperationException ignored) {
            }
        }
    }

    static void forget(final UUID playerId) {
        if (playerId != null) {
            NO_JUMP_DELAY.remove(playerId);
        }
    }

    /**
     * Synchronizes the fake player's visual Pose (CROUCHING / STANDING) with {@link Player#isSneaking()}
     * so nearby clients see the authentic crouch animation and lowered hitbox while repairing/reviving.
     */
    static void syncSneakPose(final Player player) {
        if (player == null || !player.isOnline() || !player.isValid()) {
            return;
        }
        try {
            if (player.isSneaking()) {
                if (player.getPose() != Pose.SNEAKING) {
                    player.setPose(Pose.SNEAKING, true);
                }
            } else if (player.getPose() == Pose.SNEAKING) {
                player.setPose(Pose.STANDING, false);
            }
        } catch (final Throwable ignored) {
        }
    }

    static void stop(final Player player) {
        if (player == null) {
            return;
        }
        NO_JUMP_DELAY.remove(player.getUniqueId());
        syncSneakPose(player);
        final Object handle = handle(player);
        if (handle != null) {
            try {
                setFloatField(ZZA, handle, 0.0f);
                setFloatField(XXA, handle, 0.0f);
                setFloatField(YYA, handle, 0.0f);
            } catch (final ReflectiveOperationException ignored) {
            }
        }
        player.setSprinting(false);
    }

    private static PhysicsResult fallbackVelocityStep(final Player player, final double desiredVx,
                                                      final double desiredVz, final boolean wantJump,
                                                      final boolean sprinting, final float bodyYaw,
                                                      final boolean updateRotation) {
        final boolean usingItem = player.isHandRaised() || player.isBlocking();
        final boolean sneaking = player.isSneaking();
        syncSneakPose(player);
        double vx = desiredVx;
        double vz = desiredVz;
        if (usingItem || sneaking) {
            final double slowCap = usingItem ? USING_ITEM_SPEED : SNEAK_SPEED;
            final double len = Math.hypot(vx, vz);
            if (len > slowCap) {
                vx *= slowCap / len;
                vz *= slowCap / len;
            }
        }
        final Vector current = player.getVelocity();
        double vy = current.getY();
        if (wantJump && player.isOnGround()) {
            vy = JUMP_VELOCITY;
        }
        player.setVelocity(new Vector(vx, vy, vz));
        player.setSprinting(sprinting && !usingItem && !player.isSneaking());
        if (updateRotation) {
            player.setRotation(bodyYaw, player.getLocation().getPitch());
        }
        return new PhysicsResult(player.isOnGround(), false, vx, vz);
    }

    private static void disableFlightAbilities(final Object handle) throws ReflectiveOperationException {
        if (GET_ABILITIES == null) {
            return;
        }
        final Object abilities = GET_ABILITIES.invoke(handle);
        if (abilities == null) {
            return;
        }
        if (ABILITY_MAYFLY != null && ABILITY_MAYFLY.getBoolean(abilities)) {
            ABILITY_MAYFLY.setBoolean(abilities, false);
        }
        if (ABILITY_FLYING != null && ABILITY_FLYING.getBoolean(abilities)) {
            ABILITY_FLYING.setBoolean(abilities, false);
        }
        if (ABILITY_INVULNERABLE != null && ABILITY_INVULNERABLE.getBoolean(abilities)) {
            ABILITY_INVULNERABLE.setBoolean(abilities, false);
        }
    }

    /**
     * Clears the permanent cross-dimension teleport invulnerability that Paper/NMS sets on
     * fake {@code ServerPlayer}s when teleported from Mainlobby into an arena world
     * ({@code isChangingDimension == true} and {@code connection.hasClientLoaded() == false}
     * because an {@code EmbeddedChannel} bot never sends the client load/teleport ACK packets,
     * causing {@code ServerPlayer.isInvulnerableTo} to block all zombie damage, /damage, and /kill!).
     */
    private static void clearCrossDimensionInvulnerability(final Object handle) {
        try {
            if (IS_CHANGING_DIMENSION != null && HAS_CHANGED_DIMENSION != null
                    && Boolean.TRUE.equals(IS_CHANGING_DIMENSION.invoke(handle))) {
                HAS_CHANGED_DIMENSION.invoke(handle);
            }
            if (SERVER_PLAYER_CONNECTION != null && HAS_CLIENT_LOADED != null && MARK_CLIENT_LOADED != null) {
                final Object conn = SERVER_PLAYER_CONNECTION.get(handle);
                if (conn != null && Boolean.FALSE.equals(HAS_CLIENT_LOADED.invoke(conn))) {
                    MARK_CLIENT_LOADED.invoke(conn);
                }
            }
        } catch (final Throwable ignored) {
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

    private static void setFloatField(final Field field, final Object target, final float value)
            throws IllegalAccessException {
        if (field != null) {
            field.setFloat(target, value);
        }
    }

    private static double getDoubleField(final Field field, final Object target)
            throws IllegalAccessException {
        return field != null && target != null ? field.getDouble(target) : 0.0;
    }

    private static Object findStaticFieldValue(final Class<?> primary, final Class<?> secondary,
                                               final String fieldName) {
        for (final Class<?> cls : new Class<?>[]{primary, secondary}) {
            if (cls == null) {
                continue;
            }
            try {
                final Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(null);
            } catch (final ReflectiveOperationException ignored) {
            }
        }
        return null;
    }

    private static Class<?> findClass(final String name) {
        try {
            return Class.forName(name);
        } catch (final ClassNotFoundException ignored) {
            return null;
        }
    }

    private static Constructor<?> findConstructor(final Class<?> type, final Class<?>... params) {
        if (type == null) {
            return null;
        }
        try {
            return type.getConstructor(params);
        } catch (final ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static Object findEnumConstant(final Class<?> enumClass, final String name) {
        if (enumClass == null || !enumClass.isEnum()) {
            return null;
        }
        for (final Object constant : enumClass.getEnumConstants()) {
            if (constant.toString().equals(name)) {
                return constant;
            }
        }
        return null;
    }

    private static Method findMethod(final String className, final String name, final Class<?>... params) {
        return findMethod(findClass(className), name, params);
    }

    private static Method findMethod(final Class<?> type, final String name, final Class<?>... params) {
        if (type == null) {
            return null;
        }
        for (final Class<?> p : params) {
            if (p == null) {
                return null;
            }
        }
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                final Method m = cursor.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (final NoSuchMethodException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }

    private static Field findField(final Class<?> type, final String name) {
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                final Field f = cursor.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (final NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }
}
