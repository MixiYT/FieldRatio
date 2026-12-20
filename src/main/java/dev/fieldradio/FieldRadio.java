package dev.fieldradio;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(FieldRadio.ID)
public final class FieldRadio {
    public static final String ID = "fieldradio";
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    static final net.neoforged.neoforge.registries.DeferredBlock<GuardPost> POST =
            BLOCKS.register("guard_post", GuardPost::new);
    static final DeferredItem<net.minecraft.world.item.BlockItem> POST_ITEM = ITEMS.registerSimpleBlockItem(POST);
    static final net.neoforged.neoforge.registries.DeferredBlock<AutoSpawnerBlock> AUTO_SPAWNER =
            BLOCKS.register("auto_spawner", AutoSpawnerBlock::new);
    static final DeferredItem<net.minecraft.world.item.BlockItem> AUTO_SPAWNER_ITEM = ITEMS.registerSimpleBlockItem(AUTO_SPAWNER);
    private static final DeferredRegister<net.minecraft.world.level.block.entity.BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(net.minecraft.core.registries.Registries.BLOCK_ENTITY_TYPE,ID);
    static final java.util.function.Supplier<net.minecraft.world.level.block.entity.BlockEntityType<AutoSpawnerEntity>> SPAWNER_ENTITY =
            BLOCK_ENTITIES.register("auto_spawner",() -> net.minecraft.world.level.block.entity.BlockEntityType.Builder
                    .of(AutoSpawnerEntity::new,AUTO_SPAWNER.get()).build(null));
    static final java.util.List<DeferredItem<net.minecraft.world.item.BlockItem>> POST_STYLES =
            java.util.List.of("ru", "us", "de", "fr", "jp", "titan", "borey").stream()
                    .map(code -> ITEMS.registerSimpleBlockItem(BLOCKS.register("guard_post_" + code, GuardPost::new)))
                    .toList();
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(
            net.minecraft.core.registries.Registries.ENTITY_TYPE, ID);
    static final java.util.function.Supplier<EntityType<PostEntity>> MOUNT = ENTITIES.register("mounted_post", () ->
            EntityType.Builder.<PostEntity>of(PostEntity::new, MobCategory.MISC).sized(1.05f, 1.24f)
                    .clientTrackingRange(12).updateInterval(1).build(id("mounted_post").toString()));
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(
            net.minecraft.core.registries.Registries.MENU, ID);
    static final java.util.function.Supplier<MenuType<BotMenu>> BOT_MENU =
            MENUS.register("bot", () -> IMenuTypeExtension.create(BotMenu::client));
    static final java.util.function.Supplier<MenuType<SpawnerMenu>> SPAWNER_MENU =
            MENUS.register("auto_spawner", () -> IMenuTypeExtension.create(SpawnerMenu::new));
    static final java.util.function.Supplier<EntityType<CombatBot>> BOT = ENTITIES.register("combat_bot", () ->
            EntityType.Builder.<CombatBot>of(CombatBot::new, MobCategory.CREATURE)
                    .sized(0.6f, 1.86f).clientTrackingRange(16).build(id("combat_bot").toString()));
    static final DeferredItem<Item> RADIO =
            ITEMS.registerItem("radio", RadioItem::new, new Item.Properties().stacksTo(1));
    static final DeferredItem<BotSpawner> BOT_SPAWNER =
            ITEMS.registerItem("bot_spawner", BotSpawner::new, new Item.Properties().stacksTo(1));
    static final DeferredItem<Item> ARTILLERY_ORDER = ITEMS.registerSimpleItem("artillery_order");
    static final DeferredItem<Item> AIR_ORDER = ITEMS.registerSimpleItem("air_order");
    static final DeferredItem<Item> NUCLEAR_ORDER = ITEMS.registerSimpleItem("nuclear_order");

    public FieldRadio(IEventBus modBus, ModContainer container) {
        ITEMS.register(modBus);
        BLOCKS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        modBus.addListener((net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent event) ->
                event.register(BotChunks.CONTROLLER));
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, RadioDebug::begin);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, RadioDebug::end);
        NeoForge.EVENT_BUS.addListener(RadioDebug::stop);
        NeoForge.EVENT_BUS.addListener(BotChunks::tick);
        ENTITIES.register(modBus);
        MENUS.register(modBus);
        modBus.addListener((EntityAttributeCreationEvent event) -> event.put(BOT.get(), CombatBot.attributes().build()));
        container.registerConfig(ModConfig.Type.SERVER, RadioConfig.SPEC);
        modBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey().equals(CreativeModeTabs.TOOLS_AND_UTILITIES)) {
                event.accept(RADIO);
                event.accept(AUTO_SPAWNER_ITEM);
                event.accept(BOT_SPAWNER);
                event.accept(POST_ITEM);
                for (var style : POST_STYLES) event.accept(style);
                event.accept(ARTILLERY_ORDER);
                event.accept(AIR_ORDER);
                event.accept(NUCLEAR_ORDER);
            }
        });
        modBus.addListener((RegisterPayloadHandlersEvent event) -> {
            var registrar = event.registrar("20");
            registrar.playToClient(RemoteBots.TYPE,RemoteBots.CODEC,(packet,context) -> XaeroOrders.remote(packet.data()));
            registrar.playToServer(SpawnerSettings.TYPE,SpawnerSettings.CODEC,(packet,context) -> {
                if(context.player() instanceof ServerPlayer player && player.containerMenu instanceof SpawnerMenu menu
                        && menu.containerId==packet.menu()) menu.apply(player,packet.data());
            });
            registrar.playToServer(PostFire.TYPE, PostFire.CODEC, (msg, ctx) -> {
                if (ctx.player() instanceof ServerPlayer player) GuardPost.trigger(player);
            });
            registrar.playToServer(Profile.TYPE, Profile.CODEC, (packet, context) -> {
                if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof BotMenu menu
                        && menu.containerId == packet.menu() && menu.stillValid(player))
                    menu.bot().profile(packet.role(), packet.unit());
            });
            registrar.playToClient(OpenRadio.TYPE, OpenRadio.CODEC, (packet, context) -> RadioScreen.open(packet));
            registrar.playToClient(Reply.TYPE, Reply.CODEC, (packet, context) -> RadioScreen.reply(packet));
            registrar.playToServer(Request.TYPE, Request.CODEC, (packet, context) -> {
                if (context.player() instanceof ServerPlayer player) Operations.request(player, packet);
            });
            registrar.playToServer(AreaPlan.TYPE,AreaPlan.CODEC,(msg,ctx) -> {
                if(ctx.player() instanceof ServerPlayer player)BotOrders.issue(player,msg.order(),msg.tactic(),msg.path());
            });
            registrar.playToServer(BotOrder.TYPE, BotOrder.CODEC, (packet, context) -> {
                if (context.player() instanceof ServerPlayer player) BotOrders.issue(player, packet);
            });
            registrar.playToServer(CrewOrder.TYPE, CrewOrder.CODEC, (packet, context) -> {
                if (context.player() instanceof ServerPlayer player) BotArtillery.issue(player, packet);
            });
            registrar.playToServer(MapRadio.TYPE, MapRadio.CODEC, (packet, context) -> {
                if (context.player() instanceof ServerPlayer player) Operations.openMap(player, packet.point());
            });
        });
        NeoForge.EVENT_BUS.addListener(ZoneCommands::register);
        NeoForge.EVENT_BUS.addListener(Operations::tick);
        NeoForge.EVENT_BUS.addListener(Operations::logout);
        NeoForge.EVENT_BUS.addListener(Operations::stop);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, SbwEffects::hitBlock);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, SbwEffects::hitEntity);
        NeoForge.EVENT_BUS.addListener(SbwEffects::trail);
        NeoForge.EVENT_BUS.addListener(SbwEffects::guardFlightPhysics);
        NeoForge.EVENT_BUS.addListener(SbwEffects::discardSavedFlight);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, SbwEffects::excludeAircraftFromBlast);
        NeoForge.EVENT_BUS.addListener(SbwEffects::guardPreciseInteraction);
        NeoForge.EVENT_BUS.addListener(SbwEffects::guardInteraction);
        NeoForge.EVENT_BUS.addListener(CombatBot::guardFriendlyDamage);
        NeoForge.EVENT_BUS.addListener(DefenseAI::damaged);
        NeoForge.EVENT_BUS.addListener(CombatBot::markGunProjectile);
        NeoForge.EVENT_BUS.addListener(ShotMemory::shot);
        NeoForge.EVENT_BUS.addListener(BotPerception::projectileTick);
        NeoForge.EVENT_BUS.addListener(WorldPatrols::tick);

        NeoForge.EVENT_BUS.addListener(BotTeam::monsterTick);
        NeoForge.EVENT_BUS.addListener(BotService::display);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, BotService::wound);
        NeoForge.EVENT_BUS.addListener(BotService::damage);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, BotService::death);
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) NeoForge.EVENT_BUS.addListener(TaczSupport::bulletSpawn);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, BotTeam::loot);
    }

    record RemoteBots(net.minecraft.nbt.CompoundTag data) implements CustomPacketPayload {
        static final Type<RemoteBots> TYPE=new Type<>(id("remote_bots"));
        static final StreamCodec<net.minecraft.network.RegistryFriendlyByteBuf,RemoteBots> CODEC=StreamCodec.of(
                (buffer,value) -> buffer.writeNbt(value.data()),buffer -> new RemoteBots(buffer.readNbt()));
        @Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
    }

    record SpawnerSettings(int menu,net.minecraft.nbt.CompoundTag data) implements CustomPacketPayload {
        static final Type<SpawnerSettings> TYPE=new Type<>(id("spawner_settings"));
        static final StreamCodec<net.minecraft.network.RegistryFriendlyByteBuf,SpawnerSettings> CODEC=StreamCodec.of(
                (buffer,value) -> {buffer.writeVarInt(value.menu());buffer.writeNbt(value.data());},
                buffer -> new SpawnerSettings(buffer.readVarInt(),buffer.readNbt()));
        @Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
    }

    record PostFire() implements CustomPacketPayload {
        static final Type<PostFire> TYPE = new Type<>(id("post_fire"));
        static final StreamCodec<ByteBuf, PostFire> CODEC = StreamCodec.unit(new PostFire());
        @Override public Type<PostFire> type() { return TYPE; }
    }

    record Profile(int menu, String role, String unit) implements CustomPacketPayload {
        static final Type<Profile> TYPE = new Type<>(id("profile"));
        static final StreamCodec<ByteBuf, Profile> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Profile::menu, ByteBufCodecs.stringUtf8(16), Profile::role,
                ByteBufCodecs.stringUtf8(16), Profile::unit, Profile::new);
        @Override public Type<Profile> type() { return TYPE; }
    }

    record AreaPlan(BotOrder order,int tactic,java.util.List<BlockPos> path) implements CustomPacketPayload {
        static final Type<AreaPlan> TYPE=new Type<>(id("area_plan"));
        static final StreamCodec<ByteBuf,AreaPlan> CODEC=StreamCodec.composite(BotOrder.CODEC,AreaPlan::order,
                ByteBufCodecs.VAR_INT,AreaPlan::tactic,BlockPos.STREAM_CODEC.apply(ByteBufCodecs.list(BotOrders.MAX_POINTS-1)),
                AreaPlan::path,AreaPlan::new);
        @Override public Type<AreaPlan> type(){return TYPE;}
    }
    record BotOrder(int action, BlockPos point, boolean append, java.util.List<java.util.UUID> bots, int formation, int radius)
            implements CustomPacketPayload {
        static final Type<BotOrder> TYPE = new Type<>(id("bot_order"));
        static final StreamCodec<ByteBuf, BotOrder> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, BotOrder::action, BlockPos.STREAM_CODEC, BotOrder::point,
                ByteBufCodecs.BOOL, BotOrder::append, UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list(BotOrders.IDS_PER_PACKET)),
                BotOrder::bots, ByteBufCodecs.VAR_INT, BotOrder::formation, ByteBufCodecs.VAR_INT, BotOrder::radius, BotOrder::new);
        @Override public Type<BotOrder> type() { return TYPE; }
    }

    record CrewOrder(int bot, int weapon, BlockPos target, ResourceLocation ammo, int radius, int rounds)
            implements CustomPacketPayload {
        static final Type<CrewOrder> TYPE = new Type<>(id("crew_order"));
        static final StreamCodec<ByteBuf, CrewOrder> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CrewOrder::bot, ByteBufCodecs.VAR_INT, CrewOrder::weapon,
                BlockPos.STREAM_CODEC, CrewOrder::target, ResourceLocation.STREAM_CODEC, CrewOrder::ammo,
                ByteBufCodecs.VAR_INT, CrewOrder::radius, ByteBufCodecs.VAR_INT, CrewOrder::rounds, CrewOrder::new);
        @Override public Type<CrewOrder> type() { return TYPE; }
    }

    record MapRadio(BlockPos point) implements CustomPacketPayload {
        static final Type<MapRadio> TYPE = new Type<>(id("map_radio"));
        static final StreamCodec<ByteBuf, MapRadio> CODEC = BlockPos.STREAM_CODEC.map(MapRadio::new, MapRadio::point);
        @Override public Type<MapRadio> type() { return TYPE; }
    }

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }

    private static final class RadioItem extends Item {
        RadioItem(Properties properties) { super(properties); }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            if (player instanceof ServerPlayer serverPlayer) Operations.open(serverPlayer);
            return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
        }
    }

    record OpenRadio(int token, BlockPos target, int allowedModes, int heading, StrikePlan.Settings settings,
                     int artilleryDocuments, int airDocuments, int nuclearDocuments, int cooldown, int nuclearRadius)
            implements CustomPacketPayload {
        static final Type<OpenRadio> TYPE = new Type<>(id("radio_open"));
        static final StreamCodec<FriendlyByteBuf, OpenRadio> CODEC = StreamCodec.of(OpenRadio::write, OpenRadio::read);
        private static void write(FriendlyByteBuf buf, OpenRadio data) {
            buf.writeVarInt(data.token).writeBlockPos(data.target);
            buf.writeVarInt(data.allowedModes).writeVarInt(data.heading);
            buf.writeVarInt(data.settings.artilleryRounds()).writeVarInt(data.settings.formation());
            buf.writeVarInt(data.settings.waves()).writeVarInt(data.settings.bombsPerPlane());
            buf.writeVarInt(data.settings.airApproach()).writeVarInt(data.settings.artilleryApproach());
            buf.writeVarInt(data.artilleryDocuments).writeVarInt(data.airDocuments);
            buf.writeVarInt(data.nuclearDocuments).writeVarInt(data.cooldown).writeVarInt(data.nuclearRadius);
        }
        private static OpenRadio read(FriendlyByteBuf buf) {
            int token = buf.readVarInt();
            BlockPos target = buf.readBlockPos();
            int allowed = buf.readVarInt(), heading = buf.readVarInt();
            var settings = new StrikePlan.Settings(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt());
            return new OpenRadio(token, target, allowed, heading, settings,
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
        }
        @Override public Type<OpenRadio> type() { return TYPE; }
    }

    record Request(int token, int mode, int heading, BlockPos target, int spread) implements CustomPacketPayload {
        Request(int token, int mode, int heading, BlockPos target) { this(token, mode, heading, target, 100); }
        static final Type<Request> TYPE = new Type<>(id("radio_request"));
        static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::token, ByteBufCodecs.VAR_INT, Request::mode,
                ByteBufCodecs.VAR_INT, Request::heading, BlockPos.STREAM_CODEC, Request::target,
                ByteBufCodecs.VAR_INT, Request::spread, Request::new);
        @Override public Type<Request> type() { return TYPE; }
    }

    record Reply(int token, int status, int seconds) implements CustomPacketPayload {
        static final Type<Reply> TYPE = new Type<>(id("radio_reply"));
        static final StreamCodec<ByteBuf, Reply> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Reply::token, ByteBufCodecs.VAR_INT, Reply::status,
                ByteBufCodecs.VAR_INT, Reply::seconds, Reply::new);
        @Override public Type<Reply> type() { return TYPE; }
    }
}
