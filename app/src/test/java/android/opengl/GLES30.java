package android.opengl;

import java.nio.Buffer;

/**
 * Stands in for the phone's OpenGL ES 3 in tests: whatever is asked goes to {@link #paper}, which notes it down. Without one nothing
 * happens. Only what the presses for cities and for sheets ask for is here. See PaperChip and SheetPaper.
 */
public class GLES30 extends GLES20 {
    public interface Paper {
        /** The name as in WebGL 2, without gl. Gives a number where the chip gives one. */
        int call(String name, Object... with);
    }

    public static Paper paper;

    public static final int GL_R8 = 0x8229, GL_RGBA8 = 0x8058, GL_RGBA32F = 0x8814, GL_COLOR = 0x1800, GL_RED = 0x1903,
        GL_PIXEL_PACK_BUFFER = 0x88EB, GL_STREAM_READ = 0x88E1, GL_MAP_READ_BIT = 1, GL_SYNC_GPU_COMMANDS_COMPLETE = 0x9117, GL_SYNC_FLUSH_COMMANDS_BIT = 1,
        GL_ALREADY_SIGNALED = 0x911A, GL_TIMEOUT_EXPIRED = 0x911B, GL_CONDITION_SATISFIED = 0x911C, GL_WAIT_FAILED = 0x911D;

    private static int to(String name, Object... with) {
        return paper == null ? 0 : paper.call(name, with);
    }

    public static void glActiveTexture(int a) { to("activeTexture", a); }
    public static void glAttachShader(int a, int b) { to("attachShader", a, b); }
    public static void glBindBuffer(int a, int b) { to("bindBuffer", a, b); }
    public static void glBindFramebuffer(int a, int b) { to("bindFramebuffer", a, b); }
    public static void glBindTexture(int a, int b) { to("bindTexture", a, b); }
    public static void glBindVertexArray(int a) { to("bindVertexArray", a); }
    public static void glBlendFunc(int a, int b) { to("blendFunc", a, b); }
    public static void glBufferData(int a, int size, Buffer v, int c) { if (v == null) to("bufferData", a, size, c); else to("bufferData", a, size, c, v); }
    public static int glCheckFramebufferStatus(int a) { return paper == null ? GL_FRAMEBUFFER_COMPLETE : paper.call("checkFramebufferStatus", a); }
    public static int glClientWaitSync(long a, int b, long c) { return paper == null ? GL_ALREADY_SIGNALED : paper.call("clientWaitSync", (int) a, b, (int) c); }
    public static void glClearBufferfv(int a, int b, float[] v, int from) { to("clearBufferfv", a, b, v); }
    public static void glColorMask(boolean a, boolean b, boolean c, boolean d) { to("colorMask", a ? 1 : 0, b ? 1 : 0, c ? 1 : 0, d ? 1 : 0); }
    public static void glCompileShader(int a) { to("compileShader", a); }
    public static int glCreateProgram() { return to("createProgram"); }
    public static int glCreateShader(int a) { return to("createShader", a); }
    public static void glDeleteBuffers(int n, int[] ids, int from) { for (int i = 0; i < n; i++) to("deleteBuffer", ids[from + i]); }
    public static void glDeleteShader(int a) { to("deleteShader", a); }
    public static void glDeleteSync(long a) { to("deleteSync", (int) a); }
    public static void glDeleteTextures(int n, int[] ids, int from) { for (int i = 0; i < n; i++) to("deleteTexture", ids[from + i]); }
    public static void glDeleteVertexArrays(int n, int[] ids, int from) { for (int i = 0; i < n; i++) to("deleteVertexArray", ids[from + i]); }
    public static void glDisable(int a) { to("disable", a); }
    public static void glDrawArrays(int a, int b, int c) { to("drawArrays", a, b, c); }
    public static void glDrawArraysInstanced(int a, int b, int c, int d) { to("drawArraysInstanced", a, b, c, d); }
    public static void glDrawElements(int a, int b, int c, int d) { to("drawElements", a, b, c, d); }
    public static void glDrawBuffers(int n, int[] v, int from) { to("drawBuffers", (Object) java.util.Arrays.copyOfRange(v, from, from + n)); }
    public static void glEnable(int a) { to("enable", a); }
    public static void glEnableVertexAttribArray(int a) { to("enableVertexAttribArray", a); }
    public static long glFenceSync(int a, int b) { return to("fenceSync", a, b); }
    public static void glFlush() { to("flush"); }
    public static void glFramebufferTexture2D(int a, int b, int c, int d, int e) { to("framebufferTexture2D", a, b, c, d, e); }
    public static void glGenBuffers(int n, int[] out, int from) { for (int i = 0; i < n; i++) out[from + i] = to("createBuffer"); }
    public static void glGenFramebuffers(int n, int[] out, int from) { for (int i = 0; i < n; i++) out[from + i] = to("createFramebuffer"); }
    public static void glGenTextures(int n, int[] out, int from) { for (int i = 0; i < n; i++) out[from + i] = to("createTexture"); }
    public static void glGenVertexArrays(int n, int[] out, int from) { for (int i = 0; i < n; i++) out[from + i] = to("createVertexArray"); }
    public static int glGetError() { return to("getError"); }
    public static void glGetIntegerv(int a, int[] out, int from) { out[from] = to("getParameter", a); }
    public static String glGetProgramInfoLog(int a) { return ""; }
    public static void glGetProgramiv(int a, int b, int[] out, int from) { out[from] = to("getProgramParameter", a, b); }
    public static String glGetShaderInfoLog(int a) { return ""; }
    public static int glGetUniformLocation(int a, String name) { return to("getUniformLocation", a, name); }
    public static void glLinkProgram(int a) { to("linkProgram", a); }
    public static void glPixelStorei(int a, int b) { to("pixelStorei", a, b); }
    /** Paper has nothing on it: every byte is nought. */
    public static Buffer glMapBufferRange(int a, int from, int size, int b) { return to("mapBufferRange", a, from, size, b) == 0 ? null : java.nio.ByteBuffer.allocateDirect(size); }
    public static void glReadPixels(int a, int b, int c, int d, int e, int f, int at) { to("readPixels", a, b, c, d, e, f, at); }
    public static boolean glUnmapBuffer(int a) { return to("unmapBuffer", a) != 0; }
    public static void glScissor(int a, int b, int c, int d) { to("scissor", a, b, c, d); }
    public static void glShaderSource(int a, String text) { to("shaderSource", a, text); }
    public static void glTexImage2D(int a, int b, int c, int d, int e, int f, int g, int h, Buffer v) { to("texImage2D", a, b, c, d, e, f, g, h, v); }
    public static void glTexParameteri(int a, int b, int c) { to("texParameteri", a, b, c); }
    public static void glTexSubImage2D(int a, int b, int c, int d, int e, int f, int g, int h, Buffer v) { to("texSubImage2D", a, b, c, d, e, f, g, h, v); }
    public static void glUniform1f(int a, float b) { to("uniform1f", a, b); }
    public static void glUniform1fv(int a, int n, float[] v, int from) { to("uniform1fv", a, java.util.Arrays.copyOfRange(v, from, from + n)); }
    public static void glUniform1i(int a, int b) { to("uniform1i", a, b); }
    public static void glUniform1iv(int a, int n, int[] v, int from) { to("uniform1iv", a, java.util.Arrays.copyOfRange(v, from, from + n)); }
    public static void glUniform2i(int a, int b, int c) { to("uniform2i", a, b, c); }
    public static void glUniform2f(int a, float b, float c) { to("uniform2f", a, b, c); }
    public static void glUniform3fv(int a, int n, float[] v, int from) { to("uniform3fv", a, java.util.Arrays.copyOfRange(v, from, from + n * 3)); }
    public static void glUniform4f(int a, float b, float c, float d, float e) { to("uniform4f", a, b, c, d, e); }
    public static void glUniform4fv(int a, int n, float[] v, int from) { to("uniform4fv", a, java.util.Arrays.copyOfRange(v, from, from + n * 4)); }
    public static void glUniform4i(int a, int b, int c, int d, int e) { to("uniform4i", a, b, c, d, e); }
    public static void glUseProgram(int a) { to("useProgram", a); }
    public static void glVertexAttribDivisor(int a, int b) { to("vertexAttribDivisor", a, b); }
    public static void glVertexAttribPointer(int a, int b, int c, boolean d, int e, int f) { to("vertexAttribPointer", a, b, c, d ? 1 : 0, e, f); }
    public static void glViewport(int a, int b, int c, int d) { to("viewport", a, b, c, d); }
}
