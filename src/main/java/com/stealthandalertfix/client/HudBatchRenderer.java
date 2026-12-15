package com.stealthandalertfix.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/**
 * High-efficiency batched 2D HUD quad helper.
 * Consolidates hundreds of per-quad GuiGraphics.fill() / GuiGraphics.blit() draw calls
 * (and redundant GuiGraphics.flush() barriers) into single batched BufferUploader submissions
 * while remaining 100% compatible with Sodium, Iris, ModernUI, and custom resource packs.
 */
public final class HudBatchRenderer {
    private HudBatchRenderer() {
    }

    public static BufferBuilder beginColorQuads() {
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
    }

    public static void addColorRect(BufferBuilder bb, Matrix4f pose, float x1, float y1, float x2, float y2, float z, int argb) {
        if (x1 == x2 || y1 == y2) return;
        float minX = Math.min(x1, x2);
        float maxX = Math.max(x1, x2);
        float minY = Math.min(y1, y2);
        float maxY = Math.max(y1, y2);

        bb.addVertex(pose, minX, minY, z).setColor(argb);
        bb.addVertex(pose, minX, maxY, z).setColor(argb);
        bb.addVertex(pose, maxX, maxY, z).setColor(argb);
        bb.addVertex(pose, maxX, minY, z).setColor(argb);
    }

    public static void finishColorQuads(BufferBuilder bb) {
        MeshData mesh = bb.build();
        if (mesh == null) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        BufferUploader.drawWithShader(mesh);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    public static BufferBuilder beginTexturedColorQuads() {
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
    }

    public static void addTexturedQuad(
            BufferBuilder bb,
            Matrix4f pose,
            float x,
            float y,
            float width,
            float height,
            float z,
            float uPixel,
            float vPixel,
            float uWidth,
            float vHeight,
            float texWidth,
            float texHeight,
            int r,
            int g,
            int b,
            int a
    ) {
        if (width <= 0.0F || height <= 0.0F || a <= 0) return;
        float x2 = x + width;
        float y2 = y + height;
        float u0 = uPixel / texWidth;
        float u1 = (uPixel + uWidth) / texWidth;
        float v0 = vPixel / texHeight;
        float v1 = (vPixel + vHeight) / texHeight;

        bb.addVertex(pose, x, y, z).setUv(u0, v0).setColor(r, g, b, a);
        bb.addVertex(pose, x, y2, z).setUv(u0, v1).setColor(r, g, b, a);
        bb.addVertex(pose, x2, y2, z).setUv(u1, v1).setColor(r, g, b, a);
        bb.addVertex(pose, x2, y, z).setUv(u1, v0).setColor(r, g, b, a);
    }

    public static void finishTexturedColorQuads(BufferBuilder bb, ResourceLocation texture) {
        MeshData mesh = bb.build();
        if (mesh == null) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        BufferUploader.drawWithShader(mesh);
        RenderSystem.disableBlend();
    }

    public static int toByte(float c) {
        return Math.clamp(Math.round(c * 255.0F), 0, 255);
    }
}
