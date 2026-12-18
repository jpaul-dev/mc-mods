package io.github.pirut.chunks3.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/** Actual FBO completeness and saved stencil/depth, not a mock of GL calls. */
@EnabledIfEnvironmentVariable(named = "EARTH_GL_TESTS", matches = "1")
class WaterStencilSwapGlTest {
    private static long window;

    @BeforeAll static void open() {
        assertTrue(GLFW.glfwInit());
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
        window = GLFW.glfwCreateWindow(16, 16, "Water stencil regression", 0, 0);
        assertNotEquals(0, window);
        GLFW.glfwMakeContextCurrent(window);
        GL.createCapabilities();
        System.out.println("STENCIL_GPU " + GL11C.glGetString(GL11C.GL_RENDERER));
    }

    @AfterAll static void close() {
        GL.setCapabilities(null);
        if (window != 0) GLFW.glfwDestroyWindow(window);
        GLFW.glfwTerminate();
    }

    private static int texture(int format, boolean stencil) {
        int id = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, id);
        int pixels = stencil ? GL30C.GL_DEPTH_STENCIL : GL11C.GL_DEPTH_COMPONENT;
        int type = format == GL30C.GL_DEPTH24_STENCIL8 ? GL30C.GL_UNSIGNED_INT_24_8
            : stencil ? GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV : GL11C.GL_FLOAT;
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, format, 16, 16, 0, pixels, type, (ByteBuffer) null);
        return id;
    }

    @Test void packedDepthStencilRemainsCompleteAndContentsSurvive() {
        check(GL30C.GL_DEPTH24_STENCIL8, true);
        check(GL30C.GL_DEPTH32F_STENCIL8, true);
    }

    @Test void ordinaryDepthWithoutStencilStillWorks() {
        check(GL30C.GL_DEPTH_COMPONENT24, false);
        check(GL30C.GL_DEPTH_COMPONENT32F, false);
    }

    private static void check(int format, boolean stencil) {
        int original = texture(format, stencil), scratch = texture(GL30C.GL_DEPTH_COMPONENT32F, false);
        int fbo = GL30C.glGenFramebuffers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, fbo);
            GL11C.glDrawBuffer(GL11C.GL_NONE); GL11C.glReadBuffer(GL11C.GL_NONE);
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER,
                stencil ? GL30C.GL_DEPTH_STENCIL_ATTACHMENT : GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, original, 0);
            assertEquals(GL30C.GL_FRAMEBUFFER_COMPLETE, GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER));
            if (stencil) {
                GL30C.glClearBufferfi(GL30C.GL_DEPTH_STENCIL, 0, .75f, 0x5a);
                // Negative control reproduces the original far-water failure.
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, scratch, 0);
                assertNotEquals(GL30C.GL_FRAMEBUFFER_COMPLETE, GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER));
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, original, 0);
            } else {
                GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[] {.75f});
            }
            WaterStencilSwap swap = new WaterStencilSwap();
            swap.detach();
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, scratch, 0);
            assertEquals(GL30C.GL_FRAMEBUFFER_COMPLETE, GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER));
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[] {.25f});
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, original, 0);
            swap.restore();
            assertEquals(GL30C.GL_FRAMEBUFFER_COMPLETE, GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER));
            FloatBuffer depth = stack.mallocFloat(1);
            GL11C.glReadPixels(0, 0, 1, 1, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, depth);
            assertEquals(.75f, depth.get(0), .0001f, "original depth must not be overwritten");
            if (stencil) {
                ByteBuffer saved = stack.malloc(4);
                GL11C.glReadPixels(0, 0, 1, 1, GL11C.GL_STENCIL_INDEX, GL11C.GL_UNSIGNED_BYTE, saved);
                assertEquals(0x5a, saved.get(0) & 255, "original stencil must survive the water draw");
            }
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
        } finally {
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
            GL30C.glDeleteFramebuffers(fbo);
            GL11C.glDeleteTextures(original); GL11C.glDeleteTextures(scratch);
        }
    }
}
