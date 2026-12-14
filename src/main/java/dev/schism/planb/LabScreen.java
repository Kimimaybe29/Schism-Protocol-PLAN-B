package dev.schism.planb;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

final class LabScreen extends Screen {
    enum Page { SELECT, MANAGE, INVENTORY }
    final Page page;
    String shownPlayer = "";
    LabScreen(Page page) { super(Component.literal("Schism Protocol")); this.page = page; }

    @Override protected void init() {
        if (page == Page.SELECT) {
            for (int i = 0; i < 2; ++i) {
                final boolean b = i == 1;
                addRenderableWidget(Button.builder(Component.literal(b ? "Player B" : "Player A"), button -> {
                    PlanB.select(b);
                    onClose();
                }).bounds(width / 2 - 55, height / 2 - 20 + 24 * i, 110, 20).build());
            }
        }
        if (page == Page.MANAGE)
            addRenderableWidget(Button.builder(Component.literal("Disconnect A + B"), button -> {
                PlanB.releaseControl();
                onClose();
            }).bounds(width / 2 - 65, height / 2 + 10, 130, 20).build());
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean keyPressed(KeyEvent key) {
        if (page == Page.INVENTORY && minecraft.options.keyInventory.matches(key)) { onClose(); return true; }
        return super.keyPressed(key);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mx, int my, float partialTick) {
        var view = PlanB.view();
        shownPlayer = view == null ? "" : view.name();
        if (page == Page.INVENTORY) {
            int left = (width - 182) / 2, top = (height - 122) / 2;
            gui.fill(left, top, left + 182, top + 122, 0xF0202126);
            gui.centeredText(font, "Inventory: " + shownPlayer + " (read-only)", width / 2, top + 9, 0xFFFFFFFF);
            if (view != null)
                for (int i = 0; i < 36; i++) drawSlot(gui, view, i,
                        left + 10 + (i % 9) * 18, top + 29 + (i < 9 ? 62 : ((i - 9) / 9) * 18));
        } else {
            gui.fill(width / 2 - 112, height / 2 - 62, width / 2 + 112, height / 2 + 44, 0xF0202126);
            gui.centeredText(font, page == Page.SELECT ? "Select player" : "Manage local players", width / 2, height / 2 - 49, 0xFFFFFFFF);
            gui.centeredText(font, page == Page.SELECT ? "Current: " + shownPlayer : PlanB.linkSummary(),
                    width / 2, height / 2 - 34, 0xFFE5E6E9);
        }
        super.extractRenderState(gui, mx, my, partialTick);
    }

    static void drawSlot(GuiGraphicsExtractor gui, RealmView model, int i, int x, int y) {
        gui.fill(x - 1, y - 1, x + 17, y + 17, i == model.slot() ? 0xFFD4BA6F : 0xFF4B4D58);
        gui.fill(x, y, x + 16, y + 16, 0xE016171C);
        var stack = model.items()[i];
        if (!stack.isEmpty()) {
            gui.fakeItem(stack, x, y);
            gui.itemDecorations(net.minecraft.client.Minecraft.getInstance().font, stack, x, y);
        }
    }
}
