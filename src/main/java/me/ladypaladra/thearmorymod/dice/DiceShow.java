package me.ladypaladra.thearmorymod.dice;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.protocol.packets.interface_.EventTitleStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.camera.CameraEffect;
import com.hypixel.hytale.protocol.ColorLight;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelParticle;
import com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.modules.entity.EntityModule;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.EventTitleUtil;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Everything a roll shows and says: the clack of each bounce, the awakening of the face that lands on top, the chat
 * line, the big carved number, and the band's own touch, up to the Avatar's Favour and the Veil. All of it is
 * cosmetic.
 *
 * <p>Every particle and sound is named here and looked up once the assets load. One that is missing is skipped with a
 * single warning, so a renamed asset costs a sparkle, never a roll.</p>
 */
public final class DiceShow {

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /**
     * Blocks within which players read the roll in chat, and see the big number.
     */
    static final double CHAT_RANGE = 24.0;
    static final double NUMBER_RANGE = 32.0;

    /**
     * Whether rolls are written in chat: the server owner's DiceRollsInChat, off by default so a busy server's chat
     * is not filled with rolls. Set once at setup, before any die can be thrown.
     */
    static volatile boolean rollsInChat = false;

    /**
     * Ticks the big number stays: longer for the extremes, longest for a D100's.
     */
    static final int NUMBER_LIFE = 90;
    static final int EXTREME_LIFE = 135;
    static final int GRAND_LIFE = 180;

    static final String ROLLED = "server.armoryDice.rolled";
    static final String ROLLED_MANY = "server.armoryDice.rolledMany";
    static final String TITLE_FAVOUR = "server.armoryDice.favourTitle";
    static final String TITLE_VEIL = "server.armoryDice.veilTitle";

    /**
     * Seconds a D100 extreme's title stays on screen, and fades in and out: about as long as its grand show.
     */
    static final float TITLE_SECONDS = 4.0f;
    static final float TITLE_FADE_IN = 0.5f;
    static final float TITLE_FADE_OUT = 1.5f;

    static final String SOUND_BOUNCE = "SFX_Stone_Hit";
    static final String SOUND_AWAKEN = "SFX_MemoryMote";
    static final String SOUND_PICK_UP = "SFX_Player_Pickup_Item";
    static final String SOUND_FAVOUR = "SFX_Avatar_Powers_Enable";
    static final String SOUND_FAVOUR_NEAR = "SFX_Runebinders_Lattice_Unlock_Local";
    static final String SOUND_VEIL = "SFX_Emit_Void_Whispers";
    static final String SOUND_VEIL_STRIKE = "SFX_Emit_Dungeon_Goblin_Void_Strike";
    static final String SHAKE_VEIL = "Impact_Light";

    /**
     * Blocks within which the Veil shakes the screen, and the Favour's stinger plays.
     */
    static final double SHAKE_RANGE = 8.0;
    static final double STINGER_RANGE = 16.0;

    private static final Set<String> warned = new HashSet<>();

    private DiceShow() {
    }

    /**
     * Checks every effect the shows name, once the assets are loaded, and reports each that is missing.
     */
    static void resolve() {
        for (String sound : List.of(SOUND_BOUNCE, SOUND_AWAKEN, SOUND_PICK_UP, SOUND_FAVOUR, SOUND_FAVOUR_NEAR,
                SOUND_VEIL, SOUND_VEIL_STRIKE, DiceCharge.SOUND_FULL, DiceCharge.SOUND_FULL_SHIMMER)) {
            if (SoundEvent.getAssetMap().getIndex(sound) == SoundEvent.EMPTY_ID) {
                warnOnce("sound " + sound);
            }
        }
        if (CameraEffect.getAssetMap().getAsset(SHAKE_VEIL) == null) {
            warnOnce("camera effect " + SHAKE_VEIL);
        }
    }

    /**
     * The die's own part of a bounce: its rune sparks, and its stone clack where the ground gave no sound of its own.
     * Over a block that answered, the sparks are smaller, so the block's own dust leads.
     */
    static void bounce(@Nonnull DieColour colour, @Nonnull Vector3d at, double struck, boolean groundAnswered,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        if (struck < 1.0) {
            return;
        }
        if (!groundAnswered) {
            float pitch = 1.35f + ThreadLocalRandom.current().nextFloat() * 0.45f;
            sound(SOUND_BOUNCE, at, GroundSound.volume(struck), pitch, commandBuffer);
        }
        particles("Armory_Dice_Bounce_" + colour.light(), at, groundAnswered ? 0.65f : 1.0f, commandBuffer);
    }

    static void awaken(@Nonnull DieColour colour, @Nonnull Vector3d spot, @Nonnull DieShape.Face face,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        Vector3d top = new Vector3d(spot).add(0.0, face.restHeight(), 0.0);
        particles("Armory_Dice_Awaken_" + colour.light(), top, 1.0f, commandBuffer);
        sound(SOUND_AWAKEN, top, 0.55f, 1.15f, commandBuffer);
    }

    static void pickedUp(@Nonnull Vector3d at, @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        sound(SOUND_PICK_UP, at, 0.8f, 1.0f, commandBuffer);
    }

    /**
     * Reads a finished throw out: the chat line, then for each item its number and its band's show.
     */
    static void announce(@Nonnull ThrowGroup group, @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        List<ThrowGroup.Roll> rolls = group.rolls();
        if (rolls.isEmpty()) {
            return;
        }
        DieType type = group.type();
        // A D100's pair is shown in its tens die's colour, the die read first.
        DieColour lead = group.item().colour(0);
        chat(group, rolls, commandBuffer);
        // What a handful must play once however many of its dice hit an extreme: the stinger and the title.
        Set<String> once = new HashSet<>();
        for (ThrowGroup.Roll roll : rolls) {
            RollBand band = RollBand.of(roll.value(), type.sides());
            RollBand.Tier tier = RollBand.Tier.of(type);
            number(roll, band, lead, type, group.owner(), commandBuffer);
            bandShow(roll.at(), band, tier, lead, once, commandBuffer);
            if (band == RollBand.FAVOUR || band == RollBand.VEIL) {
                takeOver(roll.dice(), band == RollBand.FAVOUR ? DieGlow.Style.FAVOUR : DieGlow.Style.VEIL, tier,
                        commandBuffer);
                if (tier == RollBand.Tier.GRAND && once.add("title")) {
                    title(group, roll, band, commandBuffer);
                }
            }
        }
    }

    /**
     * Gives an extreme's dice their part of the show: the Favour's gold light and lift, the Veil's crimson gutter,
     * shudder and dark marks (DieGlow). It runs once the buffer has added the dice, since the last die of a throw
     * lands in the same instant it is read.
     */
    private static void takeOver(@Nonnull List<Ref<EntityStore>> dice, @Nonnull DieGlow.Style style,
                                 @Nonnull RollBand.Tier tier, @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        DiceCatalog catalog = DiceModule.catalog();
        if (catalog == null) {
            return;
        }
        for (Ref<EntityStore> ref : dice) {
            commandBuffer.run(store -> {
                if (!ref.isValid()) {
                    return;
                }
                LandedDie die = store.getComponent(ref, DiceModule.landedType());
                TransformComponent where = store.getComponent(ref, TransformComponent.getComponentType());
                if (where == null || die == null || die.shape() == null
                        || !catalog.shapes().containsKey(die.shape())) {
                    return;
                }
                DieColour colour = catalog.colourOf(die.item(), die.shape());
                DieGlow glow = store.getComponent(ref, DiceModule.glowType());
                DieGlow fresh = glow != null ? glow : new DieGlow(colour.glow());
                fresh.begin(style, tier, where.getPosition(), where.getRotation().yaw(), colour.texture(),
                        colour.darkTexture());
                if (glow == null) {
                    store.putComponent(ref, DiceModule.glowType(), fresh);
                }
            });
        }
    }

    /**
     * A D100's extreme puts its name on the screen of every player near, and of the thrower wherever they are: the
     * Favour in the game's major style, the Veil in its void style. The roll's chat line is the title's second line.
     */
    private static void title(@Nonnull ThrowGroup group, @Nonnull ThrowGroup.Roll roll, @Nonnull RollBand band,
                              @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        boolean favour = band == RollBand.FAVOUR;
        Message primary = Message.translation(favour ? TITLE_FAVOUR : TITLE_VEIL);
        Message secondary = Message.translation(ROLLED).param("player", group.ownerName())
                .param("die", group.type().name()).param("result", roll.value());
        EventTitleStyle style = favour ? EventTitleStyle.Major : EventTitleStyle.VoidEviction;
        Set<Ref<EntityStore>> shown = new HashSet<>(playersNear(roll.at(), NUMBER_RANGE, commandBuffer));
        Ref<EntityStore> thrower = commandBuffer.getExternalData().getRefFromUUID(group.owner());
        if (thrower != null && thrower.isValid()) {
            shown.add(thrower);
        }
        for (Ref<EntityStore> ref : shown) {
            PlayerRef player = commandBuffer.getComponent(ref, PlayerRef.getComponentType());
            if (player != null) {
                EventTitleUtil.showEventTitleToPlayer(player, primary, secondary, style, null, TITLE_SECONDS,
                        TITLE_FADE_IN, TITLE_FADE_OUT);
            }
        }
    }

    private static void chat(@Nonnull ThrowGroup group, @Nonnull List<ThrowGroup.Roll> rolls,
                             @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        if (!rollsInChat) {
            return;
        }
        String die = group.type().name();
        Message line;
        if (rolls.size() == 1) {
            line = Message.translation(ROLLED).param("player", group.ownerName()).param("die", die)
                    .param("result", rolls.get(0).value());
        } else {
            StringJoiner each = new StringJoiner(", ");
            int total = 0;
            for (ThrowGroup.Roll roll : rolls) {
                each.add(Integer.toString(roll.value()));
                total += roll.value();
            }
            line = Message.translation(ROLLED_MANY).param("player", group.ownerName()).param("count", rolls.size())
                    .param("die", die).param("results", each.toString()).param("total", total);
        }
        Set<Ref<EntityStore>> told = new HashSet<>();
        for (Ref<EntityStore> ref : playersNear(rolls.get(0).at(), CHAT_RANGE, commandBuffer)) {
            told.add(ref);
            send(ref, line, commandBuffer);
        }
        // The thrower always reads their own roll, however far the die went.
        Ref<EntityStore> thrower = commandBuffer.getExternalData().getRefFromUUID(group.owner());
        if (thrower != null && thrower.isValid() && !told.contains(thrower)) {
            send(thrower, line, commandBuffer);
        }
    }

    /**
     * Raises the big number over a roll, one set of glowing digits per player near, each facing its player.
     */
    private static void number(@Nonnull ThrowGroup.Roll roll, @Nonnull RollBand band, @Nonnull DieColour lead,
                               @Nonnull DieType type, @Nonnull UUID owner,
                               @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        String digits = Integer.toString(roll.value());
        String texture = band.numberTexture(lead.light());
        int life = type == DieType.D100 ? GRAND_LIFE
                : band == RollBand.FAVOUR || band == RollBand.VEIL ? EXTREME_LIFE : NUMBER_LIFE;
        Vector3d anchor = new Vector3d(roll.at()).add(0.0, 0.45, 0.0);
        // The digit's burn follows the band: the Avatar's gold, the Veil's crimson, the die's own colour between,
        // dimmer the lower the roll, as the numbers' textures are.
        DieShape.Rgb glow = band == RollBand.FAVOUR ? DieGlow.GOLD : band == RollBand.VEIL ? DieGlow.CRIMSON : lead.glow();
        double strength = switch (band) {
            case FAVOUR, VERY_HIGH -> 1.0;
            case HIGH -> 0.9;
            case MIDDLE -> 0.8;
            case LOW, VEIL -> 0.65;
            case VERY_LOW -> 0.45;
        };
        int radius = band == RollBand.FAVOUR ? 4 : band == RollBand.VERY_LOW || band == RollBand.LOW ? 2 : 3;
        NumberShow show = new NumberShow(anchor, digits, texture, band, life, glow, strength, radius);
        for (Ref<EntityStore> viewer : playersNear(roll.at(), NUMBER_RANGE, commandBuffer)) {
            numberFor(show, viewer, commandBuffer);
        }
        // The thrower always sees their own number, however far the die went, as they always read its chat line.
        Ref<EntityStore> thrower = commandBuffer.getExternalData().getRefFromUUID(owner);
        if (thrower != null && thrower.isValid()) {
            numberFor(show, thrower, commandBuffer);
        }
    }

    /**
     * Gives one player their own tiles of a showing number, in step with the tiles already up. Does nothing for a
     * player who already has them.
     */
    static void numberFor(@Nonnull NumberShow show, @Nonnull Ref<EntityStore> viewer,
                          @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        PlayerRef player = commandBuffer.getComponent(viewer, PlayerRef.getComponentType());
        if (player == null || !show.viewers.add(player.getUuid())) {
            return;
        }
        for (int place = 0; place < show.digits.length(); place++) {
            String asset = "Armory_Dice_Number_" + show.digits.charAt(place);
            Model model = NumberTileSystems.tileModel(asset, show.texture, NumberTileSystems.SCALE * 0.35f,
                    show.light(0.35));
            if (model == null) {
                warnOnce("number model " + asset);
                return;
            }
            Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
            holder.addComponent(TransformComponent.getComponentType(),
                    new TransformComponent(show.anchor, new Rotation3f()));
            holder.addComponent(ModelComponent.getComponentType(), new ModelComponent(model));
            holder.addComponent(NetworkId.getComponentType(),
                    new NetworkId(commandBuffer.getExternalData().takeNextNetworkId()));
            NumberTile tile = new NumberTile(show, player.getUuid(), show.anchor, place, show.digits.length(), asset,
                    show.texture, show.band, show.life);
            tile.age = show.age;
            holder.addComponent(DiceModule.tileType(), tile);
            holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());
            commandBuffer.addEntity(holder, AddReason.SPAWN);
        }
    }

    private static void bandShow(@Nonnull Vector3d at, @Nonnull RollBand band, @Nonnull RollBand.Tier tier,
                                 @Nonnull DieColour lead, @Nonnull Set<String> once,
                                 @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        String colour = lead.light();
        switch (band) {
            case FAVOUR -> {
                particles("Armory_Dice_Favour_" + tier.artName() + "_" + colour, at, 1.0f, commandBuffer);
                if (tier != RollBand.Tier.MINOR) {
                    sound(SOUND_FAVOUR, at, 1.0f, 1.0f, commandBuffer);
                    int stinger = SoundEvent.getAssetMap().getIndex(SOUND_FAVOUR_NEAR);
                    if (stinger != SoundEvent.EMPTY_ID && once.add("stinger")) {
                        for (Ref<EntityStore> ref : playersNear(at, STINGER_RANGE, commandBuffer)) {
                            PlayerRef player = commandBuffer.getComponent(ref, PlayerRef.getComponentType());
                            if (player != null) {
                                SoundUtil.playSoundEvent2dToPlayer(player, stinger, SoundCategory.SFX);
                            }
                        }
                    }
                } else {
                    sound(SOUND_AWAKEN, at, 0.9f, 1.4f, commandBuffer);
                }
            }
            case VEIL -> {
                particles("Armory_Dice_Veil_" + tier.artName(), at, 1.0f, commandBuffer);
                sound(SOUND_VEIL, at, 0.9f, 0.9f, commandBuffer);
                if (tier != RollBand.Tier.MINOR) {
                    sound(SOUND_VEIL_STRIKE, at, 0.8f, 1.0f, commandBuffer);
                    shake(at, tier == RollBand.Tier.GRAND ? 0.8f : 0.5f, commandBuffer);
                }
            }
            case MIDDLE -> {
            }
            default -> particles("Armory_Dice_Band_" + band.artName() + "_" + colour, at, 1.0f, commandBuffer);
        }
    }

    private static void shake(@Nonnull Vector3d at, float strength, @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        CameraEffect effect = CameraEffect.getAssetMap().getAsset(SHAKE_VEIL);
        if (effect == null) {
            return;
        }
        for (Ref<EntityStore> ref : playersNear(at, SHAKE_RANGE, commandBuffer)) {
            PlayerRef player = commandBuffer.getComponent(ref, PlayerRef.getComponentType());
            TransformComponent where = commandBuffer.getComponent(ref, TransformComponent.getComponentType());
            if (player == null || where == null) {
                continue;
            }
            double falloff = 1.0 - where.getPosition().distanceSquared(at) / (SHAKE_RANGE * SHAKE_RANGE);
            player.getPacketHandler().write(effect.createCameraShakePacket((float) (strength * Math.max(0.2, falloff))));
        }
    }

    static void particles(@Nonnull String name, @Nonnull Vector3d at, float scale,
                                  @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        if (ParticleSystem.getAssetMap().getAsset(name) == null) {
            warnOnce("particle system " + name);
            return;
        }
        ParticleUtil.spawnParticleEffect(name, at, 0.0f, 0.0f, 0.0f, scale, 0.0f, commandBuffer);
    }

    static void sound(@Nonnull String name, @Nonnull Vector3d at, float volume, float pitch,
                              @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        int index = SoundEvent.getAssetMap().getIndex(name);
        if (index == SoundEvent.EMPTY_ID) {
            warnOnce("sound " + name);
            return;
        }
        SoundUtil.playSoundEvent3d(index, SoundCategory.SFX, at.x, at.y, at.z, volume, pitch, commandBuffer);
    }

    @Nonnull
    static List<Ref<EntityStore>> playersNear(@Nonnull Vector3d at, double range,
                                                      @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        var players = commandBuffer.getResource(EntityModule.get().getPlayerSpatialResourceType());
        List<Ref<EntityStore>> found = SpatialResource.getThreadLocalReferenceList();
        players.getSpatialStructure().collect(at, range, found);
        // Copied: the engine's list is shared by every caller on this thread.
        return new ArrayList<>(found);
    }

    private static void send(@Nonnull Ref<EntityStore> ref, @Nonnull Message line,
                             @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        PlayerRef player = commandBuffer.getComponent(ref, PlayerRef.getComponentType());
        if (player != null) {
            player.sendMessage(line);
        }
    }

    /**
     * The same model wearing another texture. The live model only: a saved entity reloads its model asset's own
     * texture, whatever was swapped in.
     */
    @Nonnull
    static Model retextured(@Nonnull Model m, @Nonnull String texture) {
        return retextured(m, texture, m.getLight());
    }

    /**
     * The same model wearing another texture and casting its own light. The light goes to every player with the
     * model, as the game's glowing creatures carry theirs.
     */
    @Nonnull
    static Model retextured(@Nonnull Model m, @Nonnull String texture, @Nullable ColorLight light) {
        return new Model(m.getModelAssetId(), m.getScale(), m.getRandomAttachmentIds(),
                m.getConditionalAttachmentIds(), m.getAttachments(), m.getBoundingBox(), m.getModel(), texture,
                m.getGradientSet(), m.getGradientId(), m.getEyeHeight(), m.getCrouchOffset(), m.getSittingOffset(),
                m.getSleepingOffset(), m.getAnimationSetMap(), m.getCamera(), light, m.getParticles(), m.getTrails(),
                m.getBlockCollisionEffects(), m.getPhysicsValues(), m.getDetailBoxes(), m.getPhobia(),
                m.getPhobiaModelAssetId());
    }

    /**
     * The same model with its trail swapped for the one of {@code band} (Faint, Bright, or null for the middle one) in
     * the light {@code light}, such as {@code Armory_Dice_Trail_Bright_Cyan}. A trail whose swap is missing stays as it
     * is, with one warning.
     */
    @Nonnull
    static Model withTrail(@Nonnull Model m, @Nullable String band, @Nonnull String light) {
        ModelParticle[] particles = m.getParticles();
        if (particles == null || particles.length == 0) {
            return m;
        }
        ModelParticle[] swapped = new ModelParticle[particles.length];
        for (int i = 0; i < particles.length; i++) {
            ModelParticle particle = particles[i].clone();
            String id = particle.getSystemId();
            if (id != null && id.startsWith(TRAIL)) {
                String banded = TRAIL + (band != null ? band + "_" : "") + light;
                if (ParticleSystem.getAssetMap().getAsset(banded) != null) {
                    particle.setSystemId(banded);
                } else {
                    warnOnce("particle system " + banded);
                }
            }
            swapped[i] = particle;
        }
        return new Model(m.getModelAssetId(), m.getScale(), m.getRandomAttachmentIds(),
                m.getConditionalAttachmentIds(), m.getAttachments(), m.getBoundingBox(), m.getModel(), m.getTexture(),
                m.getGradientSet(), m.getGradientId(), m.getEyeHeight(), m.getCrouchOffset(), m.getSittingOffset(),
                m.getSleepingOffset(), m.getAnimationSetMap(), m.getCamera(), m.getLight(), swapped, m.getTrails(),
                m.getBlockCollisionEffects(), m.getPhysicsValues(), m.getDetailBoxes(), m.getPhobia(),
                m.getPhobiaModelAssetId());
    }

    private static final String TRAIL = "Armory_Dice_Trail_";

    private static void warnOnce(@Nonnull String what) {
        synchronized (warned) {
            if (warned.add(what)) {
                LOGGER.atWarning().log("Dice show: %s is missing and is skipped", what);
            }
        }
    }
}
