package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class SpatialRenderer(private val context: Context) : GLSurfaceView.Renderer {

    @Volatile var tiltX = 0f
    @Volatile var tiltY = 0f
    @Volatile var intensity = 0.035f
    @Volatile var zoom = 1.08f
    @Volatile var needsReload = true

    private var program = 0
    private val textures = IntArray(3)
    private var screenRatio = 1f
    private var imageRatio = 1f

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 1f,
                 1f, -1f, 1f, 1f,
                -1f,  1f, 0f, 0f,
                 1f,  1f, 1f, 0f
            ))
            position(0)
        }

    private val vertexShaderCode = """
        attribute vec2 aPos;
        attribute vec2 aTexCoord;
        varying vec2 vTexCoord;
        uniform vec2 uScale;
        void main() {
            gl_Position = vec4(aPos, 0.0, 1.0);
            vTexCoord = (aTexCoord - 0.5) * uScale + 0.5;
        }
    """.trimIndent()

    private val fragmentShaderCode = """
        precision mediump float;
        uniform sampler2D uBg;
        uniform sampler2D uPhoto;
        uniform sampler2D uMask;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        varying vec2 vTexCoord;

        void main() {
            vec2 uv = (vTexCoord - 0.5) / uZoom + 0.5;

            // Separate background and foreground motion with zero edge warping
            vec2 bgUV = clamp(uv + uOffset * (uIntensity * 0.45), 0.002, 0.998);
            vec2 fgUV = clamp(uv - uOffset * (uIntensity * 1.15), 0.002, 0.998);
            vec2 shadowUV = clamp(fgUV + uOffset * (uIntensity * 0.30), 0.002, 0.998);

            vec3 bgColor = texture2D(uBg, bgUV).rgb;
            vec3 fgColor = texture2D(uPhoto, fgUV).rgb;
            float fgAlpha = texture2D(uMask, fgUV).r;
            float shadowMask = texture2D(uMask, shadowUV).r;

            // Soft drop shadow beneath the floating subject
            vec3 shadedBg = mix(bgColor, bgColor * 0.82, shadowMask * (1.0 - fgAlpha) * 0.55);
            vec3 finalColor = mix(shadedBg, fgColor, fgAlpha);

            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        program = createProgram(vertexShaderCode, fragmentShaderCode)
        GLES20.glGenTextures(3, textures, 0)
        needsReload = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        screenRatio = width.toFloat() / height.toFloat()
    }

    override fun onDrawFrame(gl: GL10?) {
        if (needsReload) {
            loadTextures()
            needsReload = false
        }

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)

        val scaleX = if (imageRatio > screenRatio) screenRatio / imageRatio else 1f
        val scaleY = if (imageRatio < screenRatio) imageRatio / screenRatio else 1f

        val posLoc = GLES20.glGetAttribLocation(program, "aPos")
        val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uScale"), scaleX, scaleY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uOffset"), tiltX, tiltY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uIntensity"), intensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uZoom"), zoom)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[0])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uBg"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[1])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uPhoto"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[2])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uMask"), 2)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun loadTextures() {
        val photoFile = File(context.filesDir, "photo.png")
        val depthFile = File(context.filesDir, "depth.png")
        val bgFile = File(context.filesDir, "bg.png")
        if (!photoFile.exists() || !depthFile.exists()) return

        val photoBmp = BitmapFactory.decodeFile(photoFile.absolutePath) ?: return
        val depthBmp = BitmapFactory.decodeFile(depthFile.absolutePath) ?: return
        val bgBmp = if (bgFile.exists()) BitmapFactory.decodeFile(bgFile.absolutePath) else null

        imageRatio = photoBmp.width.toFloat() / photoBmp.height.toFloat()

        uploadTexture(textures[0], bgBmp ?: photoBmp)
        uploadTexture(textures[1], photoBmp)
        uploadTexture(textures[2], depthBmp)

        bgBmp?.recycle()
        photoBmp.recycle()
        depthBmp.recycle()
    }

    private fun uploadTexture(texId: Int, bmp: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    }

    private fun compileShader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun createProgram(vCode: String, fCode: String): Int {
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, compileShader(GLES20.GL_VERTEX_SHADER, vCode))
        GLES20.glAttachShader(prog, compileShader(GLES20.GL_FRAGMENT_SHADER, fCode))
        GLES20.glLinkProgram(prog)
        return prog
    }
}
