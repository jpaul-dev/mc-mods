package io.github.pirut.chunks3.client;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** Preserve Iris's stencil attachment while far water uses a different depth image. */
final class WaterStencilSwap {
    private int type, name, level;

    void detach() {
        int target = GL30C.GL_DRAW_FRAMEBUFFER, attachment = GL30C.GL_STENCIL_ATTACHMENT;
        type = GL30C.glGetFramebufferAttachmentParameteri(target, attachment, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
        name = type == GL11C.GL_NONE ? 0 : GL30C.glGetFramebufferAttachmentParameteri(target, attachment,
                GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        level = type == GL11C.GL_TEXTURE ? GL30C.glGetFramebufferAttachmentParameteri(target, attachment,
                GL30C.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL) : 0;
        // Packed depth/stencil must use the same image for both attachments.
        // Iris uses 2D textures here, as does FarLod's existing depth swap.
        if (name != 0) GL30C.glFramebufferTexture2D(target, attachment, GL11C.GL_TEXTURE_2D, 0, 0);
    }

    void restore() {
        if (name == 0) return;
        if (type == GL30C.GL_RENDERBUFFER)
            GL30C.glFramebufferRenderbuffer(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_STENCIL_ATTACHMENT, GL30C.GL_RENDERBUFFER, name);
        else
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_STENCIL_ATTACHMENT, GL11C.GL_TEXTURE_2D, name, level);
        type = name = level = 0;
    }
}
