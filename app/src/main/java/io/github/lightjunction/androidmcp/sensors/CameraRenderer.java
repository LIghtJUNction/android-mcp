package io.github.lightjunction.androidmcp.sensors;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.view.Surface;
import java.nio.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

/** A single EGL producer owns the HAL surface throughout source changes. Render thread only. */
final class CameraRenderer implements AutoCloseable {
    private EGLDisplay display = EGL_NO_DISPLAY;
    private EGLContext context = EGL_NO_CONTEXT;
    private EGLSurface window = EGL_NO_SURFACE;
    private final FloatBuffer quad = ByteBuffer.allocateDirect(8*4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().put(new float[]{-1,-1, 1,-1, -1,1, 1,1});
    private final int[] texture = new int[2];
    private final int[] programs = new int[2];
    private final float[] matrix = new float[16];
    private final int width, height;
    private static final int EXTERNAL = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;

    CameraRenderer(Surface output,int w,int h) {
        width = w;
        height = h;
        quad.position(0);
        try {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
            check(!EGL_NO_DISPLAY.equals(display) && eglInitialize(display,null,0,null,0));
            int[] attributes = {EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,
                    EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            check(eglChooseConfig(display,attributes,0,configs,0,1,count,0) && count[0] == 1);
            context = eglCreateContext(display,configs[0],EGL_NO_CONTEXT,
                    new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
            check(!EGL_NO_CONTEXT.equals(context));
            window = eglCreateWindowSurface(display,configs[0],output,new int[]{EGL_NONE},0);
            check(!EGL_NO_SURFACE.equals(window) && eglMakeCurrent(display,window,window,context));
            glGenTextures(2,texture,0);
            for (int i=0;i<2;i++) {
                int target = i==0 ? GL_TEXTURE_2D : EXTERNAL;
                glBindTexture(target,texture[i]);
                glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
                glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
                glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
                programs[i] = program(i==1);
            }
            check(glGetError() == GL_NO_ERROR);
        } catch (RuntimeException failed) { close(); throw failed; }
    }

    private static void check(boolean ok) {
        if (!ok) throw new IllegalStateException("虚拟摄像头渲染失败");
    }

    private static int shader(int type,String code) {
        int shader = glCreateShader(type);
        glShaderSource(shader,code);
        glCompileShader(shader);
        int[] status = new int[1];
        glGetShaderiv(shader,GL_COMPILE_STATUS,status,0);
        check(status[0] == GL_TRUE);
        return shader;
    }

    private static int program(boolean external) {
        int vertex = shader(GL_VERTEX_SHADER,
                "attribute vec2 p; varying vec2 uv; uniform mat4 m; uniform vec2 crop;" +
                "void main(){gl_Position=vec4(p,0.,1.);uv=(m*vec4(0.5+0.5*p*crop,0.,1.)).xy;}");
        int fragment = shader(GL_FRAGMENT_SHADER,
                (external ? "#extension GL_OES_EGL_image_external : require\n" : "") +
                "precision mediump float; varying vec2 uv; uniform " +
                (external ? "samplerExternalOES" : "sampler2D") +
                " tex;void main(){gl_FragColor=vec4(texture2D(tex,uv).rgb,1.);}");
        int program = glCreateProgram();
        glAttachShader(program,vertex);
        glAttachShader(program,fragment);
        glBindAttribLocation(program,0,"p");
        glLinkProgram(program);
        glDeleteShader(vertex);
        glDeleteShader(fragment);
        int[] status = new int[1];
        glGetProgramiv(program,GL_LINK_STATUS,status,0);
        check(status[0] == GL_TRUE);
        return program;
    }

    SurfaceTexture decoder() { return new SurfaceTexture(texture[1]); }

    void upload(Bitmap bitmap) {
        glBindTexture(GL_TEXTURE_2D,texture[0]);
        GLUtils.texImage2D(GL_TEXTURE_2D,0,bitmap,0);
        check(glGetError() == GL_NO_ERROR);
    }

    void draw(SurfaceTexture decoder,int sourceWidth,int sourceHeight) {
        int index = decoder == null ? 0 : 1;
        int program = programs[index];
        if (decoder != null) decoder.getTransformMatrix(matrix);
        else {
            Matrix.setIdentityM(matrix,0);
            matrix[5] = -1;
            matrix[13] = 1;
        }
        float aspect = (float)sourceWidth*height/(sourceHeight*width);
        glViewport(0,0,width,height);
        glUseProgram(program);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(decoder == null ? GL_TEXTURE_2D : EXTERNAL, texture[index]);
        glUniformMatrix4fv(glGetUniformLocation(program,"m"),1,false,matrix,0);
        glUniform2f(glGetUniformLocation(program,"crop"),Math.min(1,1/aspect),Math.min(1,aspect));
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,quad);
        glEnableVertexAttribArray(0);
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
        check(glGetError()==GL_NO_ERROR && eglSwapBuffers(display,window));
    }

    @Override public void close() {
        if (EGL_NO_DISPLAY.equals(display)) return;
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        if (!EGL_NO_SURFACE.equals(window)) eglDestroySurface(display,window);
        if (!EGL_NO_CONTEXT.equals(context)) eglDestroyContext(display,context);
        eglReleaseThread();
        eglTerminate(display);
        display = EGL_NO_DISPLAY;
    }
}
