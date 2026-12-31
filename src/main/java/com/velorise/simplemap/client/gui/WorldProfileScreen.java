package com.velorise.simplemap.client.gui;

import com.velorise.simplemap.client.WorldIdentityManager;
import com.velorise.simplemap.client.WorldIdentityManager.WorldProfile;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Manages multiplayer/singleplayer map profiles, address aliases,
 * seed-matched suggestions, renaming, deletion, and backup-first merging.
 */
public class WorldProfileScreen extends Screen {
    private static final int ROW_HEIGHT = 38;
    private static final int PANEL_MAX_WIDTH = 440;
    private static final int PANEL_MAX_HEIGHT = 310;

    private final Screen parent;
    private final List<WorldProfile> profiles = new ArrayList<>();
    private int selectedIndex = -1;
    private double scrollAmount;
    private boolean merging;
    private String statusText = "";
    private int statusColor = 0xFF8BE9A8;

    private int panelLeft;
    private int panelTop;
    private int panelWidth;
    private int panelHeight;

    private Button linkButton;
    private Button mergeButton;
    private Button renameButton;
    private Button unlinkButton;
    private Button deleteButton;
    private Button doneButton;

    public WorldProfileScreen(Screen parent) {
        super(Component.translatable("gui.simplemap.world_profiles.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(PANEL_MAX_WIDTH, this.width - 24);
        panelHeight = Math.min(PANEL_MAX_HEIGHT, this.height - 24);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;

        int btnY = panelTop + panelHeight - 28;
        int gap = 4;
        int btnCount = 6;
        int btnW = (panelWidth - 20 - gap * (btnCount - 1)) / btnCount;
        int bx = panelLeft + 10;

        linkButton = Button.builder(
                Component.translatable("gui.simplemap.world_profiles.link"),
                b -> onLinkSelected()).bounds(bx, btnY, btnW, 20).build();
        this.addRenderableWidget(linkButton);
        bx += btnW + gap;

        mergeButton = Button.builder(
                Component.translatable("gui.simplemap.world_profiles.merge"),
                b -> onMergeSelected()).bounds(bx, btnY, btnW, 20).build();
        this.addRenderableWidget(mergeButton);
        bx += btnW + gap;

        renameButton = Button.builder(
                Component.translatable("gui.simplemap.world_profiles.rename"),
                b -> onRenameSelected()).bounds(bx, btnY, btnW, 20).build();
        this.addRenderableWidget(renameButton);
        bx += btnW + gap;

        unlinkButton = Button.builder(
                Component.translatable("gui.simplemap.world_profiles.unlink"),
                b -> onUnlinkCurrent()).bounds(bx, btnY, btnW, 20).build();
        this.addRenderableWidget(unlinkButton);
        bx += btnW + gap;

        deleteButton = Button.builder(
                Component.translatable("gui.simplemap.world_profiles.delete"),
                b -> onDeleteSelected()).bounds(bx, btnY, btnW, 20).build();
        this.addRenderableWidget(deleteButton);
        bx += btnW + gap;

        doneButton = Button.builder(
                Component.translatable("gui.simplemap.done"),
                b -> onClose()).bounds(bx, btnY, btnW, 20).build();
        this.addRenderableWidget(doneButton);

        reloadProfiles();
    }

    private void reloadProfiles() {
        String prevId = (selectedIndex >= 0 && selectedIndex < profiles.size())
                ? profiles.get(selectedIndex).id() : null;
        profiles.clear();
        if (this.minecraft != null) {
            profiles.addAll(WorldIdentityManager.getInstance().listProfiles(this.minecraft));
        }
        selectedIndex = -1;
        if (prevId != null) {
            for (int i = 0; i < profiles.size(); i++) {
                if (prevId.equals(profiles.get(i).id())) {
                    selectedIndex = i;
                    break;
                }
            }
        }
        if (selectedIndex < 0 && !profiles.isEmpty()) {
            selectedIndex = 0;
        }
        clampScroll();
        updateActionStates();
    }

    private WorldProfile selectedProfile() {
        return (selectedIndex >= 0 && selectedIndex < profiles.size())
                ? profiles.get(selectedIndex) : null;
    }

    private void updateActionStates() {
        WorldIdentityManager mgr = WorldIdentityManager.getInstance();
        String addr = mgr.getCurrentNormalizedAddress();
        boolean isMp = !addr.isEmpty() && !mgr.isCurrentSingleplayer();
        WorldProfile sel = selectedProfile();
        boolean hasSel = sel != null && !merging;

        if (linkButton != null) {
            linkButton.active = hasSel && isMp && !sel.active();
        }
        if (mergeButton != null) {
            mergeButton.active = hasSel && isMp && !sel.active()
                    && mgr.getCurrentWorldDir() != null;
        }
        if (renameButton != null) {
            renameButton.active = hasSel;
        }
        if (unlinkButton != null) {
            unlinkButton.active = !merging && isMp && mgr.hasManualAliasForCurrentAddress();
        }
        if (deleteButton != null) {
            deleteButton.active = hasSel && !sel.active() && !sel.singleplayer();
        }
        if (doneButton != null) {
            doneButton.active = !merging;
        }
    }

    private void onLinkSelected() {
        WorldProfile sel = selectedProfile();
        WorldIdentityManager mgr = WorldIdentityManager.getInstance();
        if (sel == null || this.minecraft == null || mgr.getCurrentNormalizedAddress().isEmpty()) return;
        mgr.linkAddressToProfile(this.minecraft, mgr.getCurrentNormalizedAddress(), sel);
        setStatus(Component.translatable("gui.simplemap.world_profiles.status_linked",
                sel.displayName()).getString(), 0xFF8BE9A8);
        reloadProfiles();
    }

    private void onUnlinkCurrent() {
        WorldIdentityManager mgr = WorldIdentityManager.getInstance();
        if (this.minecraft == null || mgr.getCurrentNormalizedAddress().isEmpty()) return;
        mgr.unlinkAddress(this.minecraft, mgr.getCurrentNormalizedAddress());
        setStatus(Component.translatable("gui.simplemap.world_profiles.status_unlinked").getString(),
                0xFFFFD580);
        reloadProfiles();
    }

    private void onMergeSelected() {
        WorldProfile sel = selectedProfile();
        WorldIdentityManager mgr = WorldIdentityManager.getInstance();
        java.io.File srcDir = mgr.getCurrentWorldDir();
        if (sel == null || srcDir == null || this.minecraft == null || sel.active()) return;
        this.minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(this);
            }
            if (!confirmed || this.minecraft == null) return;
            merging = true;
            setStatus(Component.translatable("gui.simplemap.world_profiles.status_merging").getString(),
                    0xFF38BDF8);
            updateActionStates();
            mgr.mergeProfilesAsync(this.minecraft, srcDir, sel.directory(), result -> {
                merging = false;
                if (result.success()) {
                    setStatus(Component.translatable(
                            "gui.simplemap.world_profiles.status_merged",
                            result.mergedRegions() + result.copiedRegions(),
                            result.mergedWaypoints()).getString(), 0xFF8BE9A8);
                } else {
                    setStatus(Component.translatable(
                            "gui.simplemap.world_profiles.status_error",
                            result.message()).getString(), 0xFFFF7A7A);
                }
                reloadProfiles();
            });
        }, Component.translatable("gui.simplemap.world_profiles.confirm_merge.title"),
                Component.translatable("gui.simplemap.world_profiles.confirm_merge.message",
                        sel.displayName()),
                Component.translatable("gui.simplemap.world_profiles.merge"),
                Component.translatable("gui.simplemap.cancel")));
    }

    private void onRenameSelected() {
        WorldProfile sel = selectedProfile();
        if (sel == null || this.minecraft == null) return;
        this.minecraft.gui.setScreen(new RenameProfileScreen(this, sel));
    }

    private void onDeleteSelected() {
        WorldProfile sel = selectedProfile();
        if (sel == null || sel.active() || sel.singleplayer() || this.minecraft == null) return;
        this.minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && this.minecraft != null) {
                boolean ok = WorldIdentityManager.getInstance().deleteProfile(this.minecraft, sel);
                setStatus(ok
                        ? Component.translatable("gui.simplemap.world_profiles.status_deleted",
                                sel.displayName()).getString()
                        : Component.translatable("gui.simplemap.world_profiles.status_error",
                                "Move failed").getString(),
                        ok ? 0xFFFFD580 : 0xFFFF7A7A);
            }
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(this);
            }
            reloadProfiles();
        }, Component.translatable("gui.simplemap.world_profiles.confirm_delete.title"),
                Component.translatable("gui.simplemap.world_profiles.confirm_delete.message",
                        sel.displayName()),
                Component.translatable("gui.simplemap.world_profiles.delete"),
                Component.translatable("gui.simplemap.cancel")));
    }

    private void setStatus(String text, int color) {
        this.statusText = text == null ? "" : text;
        this.statusColor = color;
    }

    private int listTop() {
        return panelTop + 44;
    }

    private int listBottom() {
        return panelTop + panelHeight - 40;
    }

    private int listLeft() {
        return panelLeft + 10;
    }

    private int listRight() {
        return panelLeft + panelWidth - 10;
    }

    private void clampScroll() {
        int visibleHeight = Math.max(1, listBottom() - listTop());
        int totalHeight = profiles.size() * ROW_HEIGHT;
        double maxScroll = Math.max(0.0, totalHeight - visibleHeight);
        if (scrollAmount < 0.0) scrollAmount = 0.0;
        if (scrollAmount > maxScroll) scrollAmount = maxScroll;
    }

    @Override
    //? if >=1.21.1 {
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
    //?} else {
    /*public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {*/
    //?}
        if (mouseX >= listLeft() && mouseX <= listRight()
                && mouseY >= listTop() && mouseY <= listBottom()) {
            scrollAmount -= scrollY * 24.0;
            clampScroll();
            return true;
        }
        //? if >=1.21.1 {
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        //?} else {
        /*return super.mouseScrolled(mouseX, mouseY, scrollY);*/
        //?}
    }

    @Override
    //? if >=1.21.11 {
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x(); double mouseY = event.y(); int button = event.button();
        if (super.mouseClicked(event, doubleClick)) return true;
    //?} else {
    /*public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;*/
    //?}
        if (button == 0 && mouseX >= listLeft() && mouseX <= listRight()
                && mouseY >= listTop() && mouseY <= listBottom()) {
            int relY = (int) (mouseY - listTop() + scrollAmount);
            int idx = relY / ROW_HEIGHT;
            if (idx >= 0 && idx < profiles.size()) {
                selectedIndex = idx;
                updateActionStates();
                return true;
            }
        }
        return false;
    }

    @Override
    //? if >=26.4 {
    /*public void extractRenderState(GuiGraphicsExtractor guiGraphics) {
        int mouseX = guiGraphics.mouseX(); int mouseY = guiGraphics.mouseY(); float partialTick = guiGraphics.partialTicks();
    *///?} else {
    public void extractRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick) {
    //?}
        guiGraphics.fill(0, 0, this.width, this.height, 0xA8000000);
        // Panel backdrop + border
        guiGraphics.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + panelHeight, 0xEE14181E);
        guiGraphics.outline(panelLeft, panelTop, panelWidth, panelHeight, 0xFF3A4656);

        // Header
        Component titleComp = Component.translatable("gui.simplemap.world_profiles.title");
        guiGraphics.text(this.font, titleComp, panelLeft + 12, panelTop + 10, 0xFFFFFFFF, false);

        String addr = WorldIdentityManager.getInstance().getCurrentNormalizedAddress();
        String subtitle = !addr.isEmpty()
                ? Component.translatable("gui.simplemap.world_profiles.current_address", addr).getString()
                : Component.translatable("gui.simplemap.world_profiles.current_singleplayer").getString();
        guiGraphics.text(this.font, trimToWidth(subtitle, panelWidth - 24),
                panelLeft + 12, panelTop + 23, 0xFF9FB0C3, false);

        if (!statusText.isEmpty()) {
            int sw = this.font.width(statusText);
            guiGraphics.text(this.font, statusText,
                    panelLeft + panelWidth - sw - 12, panelTop + 10, statusColor, false);
        }

        // Scrollable list area
        int top = listTop();
        int bottom = listBottom();
        int left = listLeft();
        int right = listRight();
        guiGraphics.fill(left, top, right, bottom, 0xFF0D1116);
        guiGraphics.outline(left, top, right - left, bottom - top, 0xFF28313E);

        SimpleDateFormat dateFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        guiGraphics.enableScissor(left + 1, top + 1, right - 1, bottom - 1);
        for (int i = 0; i < profiles.size(); i++) {
            WorldProfile p = profiles.get(i);
            int rowY = top + i * ROW_HEIGHT - (int) Math.round(scrollAmount);
            if (rowY + ROW_HEIGHT < top || rowY > bottom) continue;

            boolean selected = (i == selectedIndex);
            boolean hovered = mouseX >= left && mouseX <= right && mouseY >= rowY && mouseY < rowY + ROW_HEIGHT;
            int bg = selected ? 0xFF22364A : (hovered ? 0xFF1A222C : 0x00000000);
            if (bg != 0) {
                guiGraphics.fill(left + 2, rowY + 1, right - 2, rowY + ROW_HEIGHT - 1, bg);
            }
            if (selected) {
                guiGraphics.outline(left + 2, rowY + 1, right - left - 4, ROW_HEIGHT - 2, 0xFF4CA8E8);
            }

            // Line 1: display name + badges
            StringBuilder badges = new StringBuilder();
            if (p.active()) badges.append(" §a[ACTIVE]");
            if (p.sameSeed() && !p.active()) badges.append(" §b[SAME SEED]");
            if (p.singleplayer()) badges.append(" §e[SP]");
            String line1 = trimToWidth(p.displayName(), right - left - 140) + badges;
            guiGraphics.text(this.font, line1, left + 8, rowY + 5, 0xFFFFFFFF, false);

            // Line 2: address/folder
            String addrText = p.addresses().isEmpty()
                    ? p.directory().getName()
                    : String.join(", ", p.addresses());
            guiGraphics.text(this.font, trimToWidth(addrText, right - left - 16),
                    left + 8, rowY + 16, 0xFF8C9BAE, false);

            // Line 3: stats
            String dateStr = p.lastPlayedMs() > 0L ? dateFmt.format(new Date(p.lastPlayedMs())) : "-";
            String meta = p.regionCount() + " regions  •  "
                    + WorldIdentityManager.formatBytes(p.totalBytes()) + "  •  " + dateStr;
            guiGraphics.text(this.font, trimToWidth(meta, right - left - 16),
                    left + 8, rowY + 26, 0xFF6C7B8E, false);
        }
        guiGraphics.disableScissor();

        if (profiles.isEmpty()) {
            Component empty = Component.translatable("gui.simplemap.world_profiles.empty");
            guiGraphics.text(this.font, empty,
                    left + (right - left - this.font.width(empty)) / 2,
                    top + (bottom - top) / 2 - 4, 0xFF9FB0C3, false);
        }

        //? if >=26.4 {
        /*super.extractRenderState(guiGraphics);
        *///?} else {
        super.extractRenderState(guiGraphics, mouseX, mouseY, partialTick);
        //?}
    }

    private String trimToWidth(String text, int maxWidth) {
        if (text == null) return "";
        if (this.font.width(text) <= maxWidth) return text;
        String ellipsis = "...";
        int target = Math.max(8, maxWidth - this.font.width(ellipsis));
        String cut = this.font.plainSubstrByWidth(text, target);
        return cut + ellipsis;
    }

    @Override
    public void onClose() {
        if (merging) return;
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static final class RenameProfileScreen extends Screen {
        private final WorldProfileScreen parent;
        private final WorldProfile profile;
        private EditBox nameBox;

        private RenameProfileScreen(WorldProfileScreen parent, WorldProfile profile) {
            super(Component.translatable("gui.simplemap.world_profiles.rename"));
            this.parent = parent;
            this.profile = profile;
        }

        @Override
        protected void init() {
            int cx = this.width / 2;
            int cy = this.height / 2;
            int boxW = Math.min(260, this.width - 40);
            nameBox = new EditBox(this.font, cx - boxW / 2, cy - 10, boxW, 20,
                    Component.translatable("gui.simplemap.world_profiles.rename"));
            nameBox.setMaxLength(80);
            nameBox.setValue(profile.displayName());
            this.addRenderableWidget(nameBox);
            this.setInitialFocus(nameBox);

            int btnW = (boxW - 6) / 2;
            this.addRenderableWidget(Button.builder(
                    Component.translatable("gui.simplemap.done"),
                    b -> {
                        String val = nameBox.getValue().trim();
                        if (!val.isEmpty()) {
                            WorldIdentityManager.getInstance().renameProfile(profile, val);
                            parent.setStatus(Component.translatable(
                                    "gui.simplemap.world_profiles.status_renamed", val).getString(),
                                    0xFF8BE9A8);
                        }
                        onClose();
                    }).bounds(cx - boxW / 2, cy + 18, btnW, 20).build());
            this.addRenderableWidget(Button.builder(
                    Component.translatable("gui.simplemap.cancel"),
                    b -> onClose()).bounds(cx - boxW / 2 + btnW + 6, cy + 18, btnW, 20).build());
        }

        @Override
        //? if >=26.4 {
        /*public void extractRenderState(GuiGraphicsExtractor guiGraphics) {
            guiGraphics.fill(0, 0, this.width, this.height, 0xB8000000);
            Component title = Component.translatable("gui.simplemap.world_profiles.rename");
            guiGraphics.text(this.font, title, this.width / 2 - this.font.width(title) / 2,
                    this.height / 2 - 28, 0xFFFFFFFF, false);
            super.extractRenderState(guiGraphics);
        }
        *///?} else {
        public void extractRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTick) {
            guiGraphics.fill(0, 0, this.width, this.height, 0xB8000000);
            Component title = Component.translatable("gui.simplemap.world_profiles.rename");
            guiGraphics.text(this.font, title, this.width / 2 - this.font.width(title) / 2,
                    this.height / 2 - 28, 0xFFFFFFFF, false);
            super.extractRenderState(guiGraphics, mouseX, mouseY, partialTick);
        }
        //?}

        @Override
        public void onClose() {
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(parent);
            }
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }
}
