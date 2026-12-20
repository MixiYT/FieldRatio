package dev.fieldradio;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid=FieldRadio.ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
final class SpawnerScreen extends AbstractContainerScreen<SpawnerMenu> {
    private static final String[] KEYS = {"team","gun","skin","training","amount","interval","limit"};
    private static final int[] MAX = {0,0,0,5,100,86400,10000};
    private final EditBox[] fields = new EditBox[7];
    private boolean enabled, completing;
    private List<String> matches = List.of();
    private int matchIndex = -1;
    private EditBox completionField;
    private Component status = Component.empty();

    SpawnerScreen(SpawnerMenu menu, Inventory inventory, Component title) {
        super(menu,inventory,title);
        imageWidth=390; imageHeight=280;
        enabled=menu.data.getBoolean("enabled");
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("fieldradio.auto."+key,args);
    }

    @SubscribeEvent static void register(RegisterMenuScreensEvent event) {
        event.register(FieldRadio.SPAWNER_MENU.get(),SpawnerScreen::new);
    }

    @Override protected void init() {
        String[] previous = new String[fields.length];
        for (int i=0;i<fields.length;i++) if(fields[i]!=null) previous[i]=fields[i].getValue();
        super.init();
        for(int i=0;i<fields.length;i++) {
            final int index=i;
            var field=new EditBox(font,leftPos+150,topPos+46+i*25,226,20,tr(KEYS[i]));
            field.setMaxLength(i==1?160:i<3?64:5);
            if(i>=3)field.setFilter(s -> s.isEmpty() || s.matches("[0-9]{1,5}"));
            field.setValue(previous[i]!=null?previous[i]:i<3?menu.data.getString(KEYS[i]):Integer.toString(menu.data.getInt(KEYS[i])));
            field.setTooltip(Tooltip.create(tr(KEYS[i]+"_hint")));
            field.setResponder(value -> {
                field.setTextColor(0xffe6f4ee);
                status=Component.empty();
                if(!completing) {completionField=null;matches=List.of();matchIndex=-1;}
            });
            fields[index]=addRenderableWidget(field);
        }
        addRenderableWidget(Button.builder(stateLabel(),button -> {
            enabled=!enabled;button.setMessage(stateLabel());
        }).bounds(leftPos+12,topPos+247,172,22).tooltip(Tooltip.create(tr("toggle_hint"))).build());
        addRenderableWidget(Button.builder(tr("save"),button -> save())
                .bounds(leftPos+196,topPos+247,180,22).build());
    }

    private List<String> choices(int index) {
        if(index==0 || index==1) {
            var list=menu.data.getList(index==0?"teams":"guns",8);
            return list.stream().map(net.minecraft.nbt.Tag::getAsString).sorted().toList();
        }
        if(index==2 && minecraft.getConnection()!=null)
            return minecraft.getConnection().getOnlinePlayers().stream()
                    .map(p -> p.getProfile().getName()).sorted().toList();
        return List.of();
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(key==258) {
            for(int i=0;i<3;i++) if(fields[i].isFocused()) {
                var field=fields[i];
                if(completionField!=field || matches.isEmpty()) {
                    String prefix=field.getValue().toLowerCase(java.util.Locale.ROOT);
                    matches=choices(i).stream().filter(s -> s.toLowerCase(java.util.Locale.ROOT).startsWith(prefix)).toList();
                    completionField=field;matchIndex=-1;
                }
                if(!matches.isEmpty()) {
                    matchIndex=Math.floorMod(matchIndex+(hasShiftDown()?-1:1),matches.size());
                    completing=true;
                    field.setValue(matches.get(matchIndex));
                    completing=false;
                    return true;
                }
            }
        }
        if (key == 257 || key == 335) { save(); return true; }
        if (key != 256 && key != 258) {
            for (var field : fields) if (field.isFocused()) {
                field.keyPressed(key,scan,mods);
                return true;
            }
        }
        return super.keyPressed(key,scan,mods);
    }

    private void save() {
        var tag=new net.minecraft.nbt.CompoundTag();
        for(int i=0;i<fields.length;i++) {
            String text=fields[i].getValue().trim();
            boolean valid=true;
            if(i<3) {
                valid=i==0?choices(0).contains(text):i==1?choices(1).contains(text):text.isEmpty() || text.matches("[A-Za-z0-9_]{1,16}");
                tag.putString(KEYS[i],text);
            } else {
                int value=0;
                try {value=Integer.parseInt(text);} catch(NumberFormatException ignored) {valid=false;}
                valid &= value>=1 && value<=MAX[i];
                tag.putInt(KEYS[i],value);
            }
            if(!valid) {
                fields[i].setTextColor(0xffff7777);
                setFocused(fields[i]);
                status=tr("invalid",tr(KEYS[i]));
                return;
            }
        }
        tag.putBoolean("enabled",enabled);
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(new FieldRadio.SpawnerSettings(menu.containerId,tag));
    }

    private Component stateLabel(){return tr(enabled?"on":"off");}

    @Override protected void renderBg(GuiGraphics g,float delta,int x,int y) {
        g.fill(leftPos,topPos,leftPos+imageWidth,topPos+imageHeight,0xff152322);
        g.renderOutline(leftPos,topPos,imageWidth,imageHeight,0xff638977);
        g.fill(leftPos+1,topPos+1,leftPos+imageWidth-1,topPos+37,0xff223a33);
    }

    @Override protected void renderLabels(GuiGraphics g,int x,int y) {
        g.drawString(font,title,12,9,0xffe6f4ee,false);
        g.drawString(font,tr("alive",menu.data.getInt("alive")),12,24,0xffa4c4ae,false);
        for(int i=0;i<KEYS.length;i++)
            g.drawString(font,tr(KEYS[i]),12,52+i*25,0xffc7d9d0,false);
        g.drawString(font,status.getString().isEmpty()?tr("completion_hint"):status,12,226,
                status.getString().isEmpty()?0xffa4c4ae:0xffff8888,false);
    }

    @Override public void render(GuiGraphics g,int x,int y,float delta) {
        super.render(g,x,y,delta);
        for(int i=0;i<3;i++) {
            var field=fields[i];
            field.setSuggestion(null);
            if(field.isFocused() && field.getCursorPosition()==field.getValue().length()) {
                String prefix=field.getValue();
                choices(i).stream().filter(s -> s.startsWith(prefix) && !s.equals(prefix)).findFirst()
                        .ifPresent(s -> field.setSuggestion(s.substring(prefix.length())));
            }
        }
        renderTooltip(g,x,y);
    }
}

