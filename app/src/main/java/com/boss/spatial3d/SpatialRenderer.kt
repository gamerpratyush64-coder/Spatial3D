package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.FileInputStream
import android.view.Surface
import java.io.File
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class SpatialRenderer(private val context: Context) : GLSurfaceView.Renderer {

    @Volatile var tiltX = 0f
    @Volatile var tiltY = 0f
    @Volatile var intensity = 0.035f
    @Volatile var zoom = 1.05f
    @Volatile var needsReload = true
    @Volatile var useVideoBg = false
    @Volatile var useSeparateHomeVideo = true
    @Volatile var depthEffectEnabled = true
    @Volatile var liveDepthEffectEnabled = false
    @Volatile var dynamicVideoTracking = true
    @Volatile var preventVideoPause = true
    @Volatile var displayMaxFps = 60
    @Volatile var videoTargetFps = 60
    @Volatile var isBatterySaverPaused = false
    @Volatile private var needsVideoMaskReload = false
    @Volatile var isSurfaceVisible = true
    @Volatile private var videoNeedsRecover = false
    @Volatile var useSeparateHome = false
    @Volatile var antiShimmerEnabled = true
    @Volatile var liteMaskRam = true

    @Volatile var clockConfig = ClockConfig()
    @Volatile var transitionConfig = TransitionConfig()
    @Volatile var targetClockAlpha = 0f
    @Volatile var clockAlpha = 0f
    @Volatile var needsClockRedraw = true

    @Volatile var targetTransition = 0f
    @Volatile var transitionProgress = 0f
    private var lastFrameMs = 0L

    var onRequestAnotherFrame: (() -> Unit)? = null
    var onAnimatingChanged: ((animating: Boolean) -> Unit)? = null
    private var wasAnimating = false

    private var singleProgram = 0
    private var dualProgram = 0
    private var videoProgram = 0
    private var supportsNpotMipmap = false

    private val lockTextures = IntArray(5) // 0=bg, 1=photo, 2=mask, 3=behindOverlay, 4=frontOverlay
    private val homeTextures = IntArray(5) // 0=bg, 1=photo, 2=mask, 3=behindText, 4=frontText
    private var hasLockTextures = false
    private var hasHomeTextures = false

    private var lockVideoTexId = 0
    private var lockVideoSurfaceTexture: SurfaceTexture? = null
    private var lockVideoSurface: Surface? = null
    @Volatile private var lockVideoFrameAvailable = false

    private var homeVideoTexId = 0
    private var homeVideoSurfaceTexture: SurfaceTexture? = null
    private var homeVideoSurface: Surface? = null
    @Volatile private var homeVideoFrameAvailable = false

    private var activeMediaPlayer: MediaPlayer? = null
    private var activeVideoSlot = -1 // -1=none, 0=lock, 1=home
    @Volatile private var isVideoPreparing = false
    @Volatile private var videoPrepareStartedAtMs = 0L
    @Volatile private var lastVideoFrameArrivalMs = 0L
    private var videoResumedAtMs = 0L
    private var lastWatchdogRecoverMs = 0L
    private var syncedVideoPosMs = 0L
    private var syncedVideoUptimeMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var lastVideoRenderRequestMs = 0L
    @Volatile private var videoSessionToken = 0L
    @Volatile private var videoFramesRenderedCount = 0

    private val videoMaskTextures = IntArray(4) // 0=lockA, 1=lockB, 2=homeA, 3=homeB
    private var hasLockVideoMask = false
    private var hasHomeVideoMask = false

    private class VideoMaskSequence(
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val timesMs: LongArray,
        val buffers: Array<ByteBuffer>,
        var uploadedIdxA: Int = -1,
        var uploadedIdxB: Int = -1
    )

    @Volatile private var lockVideoSeq: VideoMaskSequence? = null
    @Volatile private var homeVideoSeq: VideoMaskSequence? = null
    @Volatile private var isBuildingLockSeq = false
    @Volatile private var isBuildingHomeSeq = false

    private var screenRatio = 0.46f
    private var lockRatio = 0.46f
    private var homeRatio = 0.46f
    private var lockVideoW = 1080; private var lockVideoH = 1920
    private var homeVideoW = 1080; private var homeVideoH = 1920
    @Volatile private var lockVideoCrop = VideoCropConfig()
    @Volatile private var homeVideoCrop = VideoCropConfig()
    private var lastTimeKey = ""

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
        varying vec2 vScreenUV;
        void main() {
            gl_Position = vec4(aPos, 0.0, 1.0);
            vScreenUV = aTexCoord;
        }
    """.trimIndent()

    // Steady-state single screen shader (5 samplers — fast, crisp, full behind+front depth for both Lock and Home!)
    private val singleFragmentShader = """
        precision mediump float;
        uniform sampler2D uBg;
        uniform sampler2D uPhoto;
        uniform sampler2D uMask;
        uniform sampler2D uBehind;
        uniform sampler2D uFront;

        uniform vec2 uScale;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uOverlayAlpha;
        uniform float uAntiShimmer;
        uniform float uDepthEnabled;

        varying vec2 vScreenUV;

        float sampleMaskAA(vec2 uv) {
            float c = texture2D(uMask, uv).r;
            if (uAntiShimmer < 0.5) {
                return smoothstep(0.08, 0.92, c);
            }
            float d = 0.0012;
            float avg = c * 0.40 +
                texture2D(uMask, clamp(uv + vec2(d, 0.0), 0.001, 0.999)).r * 0.15 +
                texture2D(uMask, clamp(uv - vec2(d, 0.0), 0.001, 0.999)).r * 0.15 +
                texture2D(uMask, clamp(uv + vec2(0.0, d), 0.001, 0.999)).r * 0.15 +
                texture2D(uMask, clamp(uv - vec2(0.0, d), 0.001, 0.999)).r * 0.15;
            return smoothstep(0.10, 0.90, avg);
        }

        void main() {
            vec2 texUV = (vScreenUV - 0.5) * uScale + 0.5;
            vec2 uv = (texUV - 0.5) / uZoom + 0.5;
            vec2 bgUV = clamp(uv + uOffset * vec2(uIntensity * 0.30, uIntensity * 0.18), 0.001, 0.999);
            vec2 ovUV = clamp(vScreenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);
            vec2 fgUV = clamp(uv - uOffset * vec2(uIntensity * 0.62, uIntensity * 0.38), 0.001, 0.999);
            vec2 shadowUV = clamp(fgUV + uOffset * vec2(uIntensity * 0.14, uIntensity * 0.09), 0.001, 0.999);

            vec3 bgColor = (uDepthEnabled > 0.5) ? texture2D(uBg, bgUV).rgb : texture2D(uPhoto, bgUV).rgb;
            vec4 behindTex = texture2D(uBehind, ovUV);
            vec4 frontTex = texture2D(uFront, ovUV);
            vec3 fgColor = texture2D(uPhoto, fgUV).rgb;
            float fgAlpha = (uDepthEnabled > 0.5) ? sampleMaskAA(fgUV) : 0.0;
            float shadowMask = (uDepthEnabled > 0.5) ? texture2D(uMask, shadowUV).r : 0.0;

            float bAlpha = behindTex.a * uOverlayAlpha;
            vec3 midLayer = bgColor * (1.0 - bAlpha) + behindTex.rgb * uOverlayAlpha;
            vec3 shadedMid = mix(midLayer, midLayer * 0.88, shadowMask * (1.0 - fgAlpha) * 0.32);
            vec3 scene = mix(shadedMid, fgColor, fgAlpha);

            float fAlpha = frontTex.a * uOverlayAlpha;
            vec3 finalColor = scene * (1.0 - fAlpha) + frontTex.rgb * uOverlayAlpha;
            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    // Lock->Home Transition shader (strictly 8 samplers max for 100% GLES 2.0 compatibility)
    private val dualFragmentShader = """
        precision mediump float;
        uniform sampler2D uLockBg;
        uniform sampler2D uLockPhoto;
        uniform sampler2D uLockMask;
        uniform sampler2D uLockBehind;
        uniform sampler2D uHomeBg;
        uniform sampler2D uHomePhoto;
        uniform sampler2D uHomeMask;
        uniform sampler2D uHomeBehind;

        uniform vec2 uLockScale;
        uniform vec2 uHomeScale;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uClockAlpha;
        uniform float uDepthEnabled;

        uniform float uTrans;
        uniform float uTransMode;
        uniform float uTransZoom;
        uniform vec2 uTransSlide;
        uniform float uTransBlur;

        varying vec2 vScreenUV;

        vec3 sampleLock(vec2 screenUV) {
            vec2 texUV = (screenUV - 0.5) * uLockScale + 0.5;
            vec2 uv = (texUV - 0.5) / uZoom + 0.5;
            vec2 bgUV = clamp(uv + uOffset * vec2(uIntensity * 0.30, uIntensity * 0.18), 0.001, 0.999);
            vec2 ovUV = clamp(screenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);
            vec2 fgUV = clamp(uv - uOffset * vec2(uIntensity * 0.62, uIntensity * 0.38), 0.001, 0.999);

            vec3 bgColor = (uDepthEnabled > 0.5) ? texture2D(uLockBg, bgUV).rgb : texture2D(uLockPhoto, bgUV).rgb;
            vec4 behindTex = texture2D(uLockBehind, ovUV);
            vec3 fgColor = texture2D(uLockPhoto, fgUV).rgb;
            float fgAlpha = (uDepthEnabled > 0.5) ? smoothstep(0.10, 0.90, texture2D(uLockMask, fgUV).r) : 0.0;

            float bAlpha = behindTex.a * uClockAlpha;
            vec3 midLayer = bgColor * (1.0 - bAlpha) + behindTex.rgb * uClockAlpha;
            return mix(midLayer, fgColor, fgAlpha);
        }

        vec3 sampleHome(vec2 screenUV) {
            vec2 texUV = (screenUV - 0.5) * uHomeScale + 0.5;
            vec2 uv = (texUV - 0.5) / uZoom + 0.5;
            vec2 bgUV = clamp(uv + uOffset * vec2(uIntensity * 0.30, uIntensity * 0.18), 0.001, 0.999);
            vec2 ovUV = clamp(screenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);
            vec2 fgUV = clamp(uv - uOffset * vec2(uIntensity * 0.62, uIntensity * 0.38), 0.001, 0.999);

            vec3 bgColor = (uDepthEnabled > 0.5) ? texture2D(uHomeBg, bgUV).rgb : texture2D(uHomePhoto, bgUV).rgb;
            vec4 behindTex = texture2D(uHomeBehind, ovUV);
            vec3 fgColor = texture2D(uHomePhoto, fgUV).rgb;
            float fgAlpha = (uDepthEnabled > 0.5) ? smoothstep(0.10, 0.90, texture2D(uHomeMask, fgUV).r) : 0.0;

            float bAlpha = behindTex.a;
            vec3 midLayer = bgColor * (1.0 - bAlpha) + behindTex.rgb;
            return mix(midLayer, fgColor, fgAlpha);
        }

        void main() {
            float inv = 1.0 - uTrans;
            float t = 1.0 - inv * inv * inv;
            vec3 finalColor;

            if (uTransMode < 0.5) {
                finalColor = mix(sampleLock(vScreenUV), sampleHome(vScreenUV), t);
            } else if (uTransMode < 1.5) {
                float z = max(0.08, uTransZoom);
                vec2 lockUV = (vScreenUV - 0.5) / (1.0 + t * z) + 0.5 + uTransSlide * t * 0.2;
                vec2 homeUV = (vScreenUV - 0.5) * (1.0 + (1.0 - t) * z * 0.65) + 0.5;
                finalColor = mix(sampleLock(clamp(lockUV, 0.001, 0.999)), sampleHome(clamp(homeUV, 0.001, 0.999)), t);
            } else if (uTransMode < 2.5) {
                vec2 lockUV = vScreenUV + vec2(uTransSlide.x * t, t);
                vec2 homeUV = (vScreenUV - 0.5) * (1.0 + (1.0 - t) * 0.08) + 0.5;
                if (lockUV.y <= 1.0 && lockUV.y >= 0.0) {
                    finalColor = mix(sampleLock(clamp(lockUV, 0.001, 0.999)), sampleHome(clamp(homeUV, 0.001, 0.999)), smoothstep(0.75, 1.0, t));
                } else {
                    finalColor = sampleHome(clamp(homeUV, 0.001, 0.999));
                }
            } else if (uTransMode < 3.5) {
                float d = length((vScreenUV - 0.5) * vec2(0.65, 1.0));
                float edge = t * 0.92;
                float mask = smoothstep(edge - 0.08, edge + 0.08, d);
                finalColor = mix(sampleHome(vScreenUV), sampleLock(vScreenUV), mask);
            } else if (uTransMode < 4.5) {
                float b = sin(t * 3.14159) * (0.014 + uTransBlur * 0.02);
                vec3 lCol = (sampleLock(clamp(vScreenUV + vec2(b, 0.0), 0.001, 0.999)) + sampleLock(clamp(vScreenUV - vec2(b, 0.0), 0.001, 0.999))) * 0.5;
                vec3 hCol = (sampleHome(clamp(vScreenUV + vec2(b, 0.0), 0.001, 0.999)) + sampleHome(clamp(vScreenUV - vec2(b, 0.0), 0.001, 0.999))) * 0.5;
                finalColor = mix(lCol, hCol, t);
            } else if (uTransMode < 5.5) {
                float dx = abs(vScreenUV.x - 0.5);
                float split = t * 0.55;
                float mask = smoothstep(split - 0.04, split + 0.04, dx);
                vec2 shiftedLockUV = vec2(vScreenUV.x < 0.5 ? vScreenUV.x + split : vScreenUV.x - split, vScreenUV.y);
                finalColor = mix(sampleHome(vScreenUV), sampleLock(clamp(shiftedLockUV, 0.001, 0.999)), mask);
            } else if (uTransMode < 6.5) {
                // Mode 6: 3D Flip (perspective horizontal card-flip)
                float angle = t * 3.14159;
                float c = abs(cos(angle));
                float persp = max(0.06, c);
                vec2 flipUV = vec2((vScreenUV.x - 0.5) / persp + 0.5, (vScreenUV.y - 0.5) / (0.85 + 0.15 * persp) + 0.5);
                if (flipUV.x < 0.0 || flipUV.x > 1.0 || flipUV.y < 0.0 || flipUV.y > 1.0) {
                    finalColor = vec3(0.03);
                } else {
                    float shade = 0.55 + 0.45 * persp;
                    finalColor = (t < 0.5 ? sampleLock(flipUV) : sampleHome(flipUV)) * shade;
                }
            } else if (uTransMode < 7.5) {
                // Mode 7: Vortex Twist
                vec2 p = vScreenUV - 0.5;
                float r = length(p);
                float twist = sin(t * 3.14159) * 3.2 * (1.0 - smoothstep(0.0, 0.85, r));
                float s = sin(twist); float co = cos(twist);
                vec2 rotUV = vec2(p.x * co - p.y * s, p.x * s + p.y * co) + 0.5;
                vec2 cUV = clamp(rotUV, 0.001, 0.999);
                finalColor = mix(sampleLock(cUV), sampleHome(cUV), t);
            } else if (uTransMode < 8.5) {
                // Mode 8: Pixel Dissolve
                float blocks = mix(180.0, 18.0, sin(t * 3.14159));
                vec2 pUV = floor(vScreenUV * blocks) / blocks;
                vec2 cUV = clamp(pUV, 0.001, 0.999);
                finalColor = mix(sampleLock(cUV), sampleHome(cUV), t);
            } else {
                // Mode 9: Glitch RGB Split
                float amp = sin(t * 3.14159) * 0.045;
                float band = sin(vScreenUV.y * 42.0 + t * 18.0);
                float shift = amp * band;
                vec2 uvR = clamp(vScreenUV + vec2(shift, 0.0), 0.001, 0.999);
                vec2 uvG = clamp(vScreenUV, 0.001, 0.999);
                vec2 uvB = clamp(vScreenUV - vec2(shift, 0.0), 0.001, 0.999);
                vec3 lRgb = vec3(sampleLock(uvR).r, sampleLock(uvG).g, sampleLock(uvB).b);
                vec3 hRgb = vec3(sampleHome(uvR).r, sampleHome(uvG).g, sampleHome(uvB).b);
                finalColor = mix(lRgb, hRgb, t);
            }

            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    private val videoFragmentShader = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uVideoBg;
        uniform sampler2D uClock;
        uniform sampler2D uFrontOverlay;
        uniform sampler2D uVideoMask;
        uniform sampler2D uVideoMaskNext;
        uniform float uMaskBlend;
        uniform float uHasVideoMask;
        uniform float uDepthEnabled;
        uniform float uAntiShimmer;
        uniform vec2 uScale;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uClockAlpha;
        uniform float uCropZoom;
        uniform vec2 uCropPan;
        uniform vec2 uCropRot;
        uniform float uCropFlip;
        varying vec2 vScreenUV;

        float sampleMaskTexAA(sampler2D tex, vec2 uv) {
            float c = texture2D(tex, uv).r;
            if (uAntiShimmer < 0.5) {
                return smoothstep(0.10, 0.90, c);
            }
            float d = 0.0015;
            float avg = c * 0.40 +
                texture2D(tex, clamp(uv + vec2(d, 0.0), 0.001, 0.999)).r * 0.15 +
                texture2D(tex, clamp(uv - vec2(d, 0.0), 0.001, 0.999)).r * 0.15 +
                texture2D(tex, clamp(uv + vec2(0.0, d), 0.001, 0.999)).r * 0.15 +
                texture2D(tex, clamp(uv - vec2(0.0, d), 0.001, 0.999)).r * 0.15;
            return smoothstep(0.12, 0.88, avg);
        }

        float sampleBlendedMaskFast(vec2 uv) {
            // Fast hardware GL_LINEAR lookup (2 taps instead of 10 -> eliminates GPU stutter at 60/120Hz!)
            float m0 = texture2D(uVideoMask, uv).r;
            if (uMaskBlend > 0.005) {
                float m1 = texture2D(uVideoMaskNext, uv).r;
                return smoothstep(0.36, 0.64, mix(m0, m1, uMaskBlend));
            }
            return smoothstep(0.30, 0.70, m0);
        }

        void main() {
            vec2 p = (vScreenUV - 0.5 - uCropPan) / (uZoom * uCropZoom);
            p *= uScale;
            p.x *= uCropFlip;
            vec2 rotP = vec2(p.x * uCropRot.x - p.y * uCropRot.y, p.x * uCropRot.y + p.y * uCropRot.x);
            vec2 baseUV = rotP + 0.5;

            vec2 bgUV = clamp(baseUV + uOffset * vec2(uIntensity * 0.30, uIntensity * 0.18), 0.001, 0.999);
            vec2 clockUV = clamp(vScreenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);

            vec3 bgColor = texture2D(uVideoBg, bgUV).rgb;
            vec4 behindTex = texture2D(uClock, clockUV);
            vec4 frontTex = texture2D(uFrontOverlay, clockUV);

            // 1) Draw Behind-Subject Clock & Custom Text over video background
            float bAlpha = behindTex.a * uClockAlpha;
            vec3 withBehind = bgColor * (1.0 - bAlpha) + behindTex.rgb * uClockAlpha;

            // 2) Experimental Live Video 3D Spatial Depth: ultra-fast 3-tap foreground parallax + soft shadow + occlusion!
            vec3 afterDepth = withBehind;
            if (uDepthEnabled > 0.5 && uHasVideoMask > 0.5) {
                vec2 fgUV = clamp(baseUV - uOffset * vec2(uIntensity * 0.48, uIntensity * 0.28), 0.001, 0.999);
                vec2 shadowUV = clamp(fgUV + uOffset * vec2(uIntensity * 0.13, uIntensity * 0.08), 0.001, 0.999);
                float fgAlpha = sampleBlendedMaskFast(fgUV);
                float shadowMask = texture2D(uVideoMask, shadowUV).r;
                vec3 fgColor = texture2D(uVideoBg, fgUV).rgb;
                vec3 shadedMid = mix(withBehind, withBehind * 0.90, shadowMask * (1.0 - fgAlpha) * 0.26);
                afterDepth = mix(shadedMid, fgColor, fgAlpha);
            }

            // 3) Draw In-Front Clock & Custom Text above the subject
            float fAlpha = frontTex.a * uClockAlpha;
            vec3 finalColor = afterDepth * (1.0 - fAlpha) + frontTex.rgb * uClockAlpha;
            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.05f, 0.06f, 0.08f, 1f)
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        supportsNpotMipmap = ext.contains("GL_OES_texture_npot")

        singleProgram = createProgram(vertexShaderCode, singleFragmentShader)
        dualProgram = createProgram(vertexShaderCode, dualFragmentShader)
        videoProgram = createProgram(vertexShaderCode, videoFragmentShader)
        GLES20.glGenTextures(5, lockTextures, 0)
        GLES20.glGenTextures(5, homeTextures, 0)
        GLES20.glGenTextures(4, videoMaskTextures, 0)

        val vTex = IntArray(2)
        GLES20.glGenTextures(2, vTex, 0)
        lockVideoTexId = vTex[0]
        homeVideoTexId = vTex[1]
        for (tid in vTex) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tid)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        try { lockVideoSurface?.release() } catch (_: Throwable) {}
        try { lockVideoSurfaceTexture?.release() } catch (_: Throwable) {}
        try { homeVideoSurface?.release() } catch (_: Throwable) {}
        try { homeVideoSurfaceTexture?.release() } catch (_: Throwable) {}

        val onFrameReady = SurfaceTexture.OnFrameAvailableListener { st ->
            val now = SystemClock.uptimeMillis()
            if (st === homeVideoSurfaceTexture) homeVideoFrameAvailable = true
            else lockVideoFrameAvailable = true
            lastVideoFrameArrivalMs = now

            if (!isSurfaceVisible || isBatterySaverPaused) return@OnFrameAvailableListener
            val maxHz = displayMaxFps.coerceIn(60, 240)
            val fpsCap = videoTargetFps.coerceIn(15, maxHz)
            if (videoFramesRenderedCount >= 3 && fpsCap < maxHz - 2) {
                val minIntervalMs = (1000L / fpsCap) - 2L
                if (now - lastVideoRenderRequestMs < minIntervalMs) return@OnFrameAvailableListener
            }
            lastVideoRenderRequestMs = now
            onRequestAnotherFrame?.invoke()
        }

        lockVideoSurfaceTexture = SurfaceTexture(lockVideoTexId).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                setOnFrameAvailableListener(onFrameReady, mainHandler)
            } else {
                setOnFrameAvailableListener(onFrameReady)
            }
        }
        lockVideoSurface = Surface(lockVideoSurfaceTexture)

        homeVideoSurfaceTexture = SurfaceTexture(homeVideoTexId).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                setOnFrameAvailableListener(onFrameReady, mainHandler)
            } else {
                setOnFrameAvailableListener(onFrameReady)
            }
        }
        homeVideoSurface = Surface(homeVideoSurfaceTexture)
        lastFrameMs = SystemClock.uptimeMillis()
        needsReload = true
        needsClockRedraw = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        screenRatio = max(1, width).toFloat() / max(1, height).toFloat()
        needsClockRedraw = true
    }

    fun pauseVideo() {
        mainHandler.post {
            try {
                if (activeMediaPlayer?.isPlaying == true) activeMediaPlayer?.pause()
            } catch (_: Throwable) {}
        }
    }

    fun markDecoderStaleForRebuild() {
        videoNeedsRecover = true
        isVideoPreparing = false
    }

    fun resumeVideo() {
        if (!useVideoBg || !isSurfaceVisible) return
        if (isBatterySaverPaused) { pauseVideo(); return }
        val wantHome = shouldUseHomeVideoSlot()
        val targetSlot = if (wantHome) 1 else 0

        if (videoNeedsRecover || activeMediaPlayer == null || activeVideoSlot != targetSlot) {
            videoNeedsRecover = false
            startSingleSlotVideoPlayer(targetSlot)
            return
        }

        if (isVideoPreparing) {
            if ((SystemClock.uptimeMillis() - videoPrepareStartedAtMs) < 3000L) return
            isVideoPreparing = false
            startSingleSlotVideoPlayer(targetSlot)
            return
        }

        mainHandler.post {
            try {
                val mp = activeMediaPlayer
                if (mp != null && !mp.isPlaying && isSurfaceVisible && !isBatterySaverPaused) {
                    mp.start()
                }
                videoResumedAtMs = SystemClock.uptimeMillis()
                syncedVideoUptimeMs = 0L
                onRequestAnotherFrame?.invoke()
            } catch (_: Throwable) {
                videoNeedsRecover = true
                onRequestAnotherFrame?.invoke()
            }
        }
    }

    fun releaseVideo() {
        val oldMp = activeMediaPlayer
        activeMediaPlayer = null
        activeVideoSlot = -1
        isVideoPreparing = false
        videoNeedsRecover = false
        if (oldMp != null) {
            mainHandler.post {
                try { oldMp.stop() } catch (_: Throwable) {}
                try { oldMp.release() } catch (_: Throwable) {}
            }
        }
    }

    private fun shouldUseHomeVideoSlot(): Boolean {
        val homeFile = File(context.filesDir, "home_video.mp4")
        val lockFile = File(context.filesDir, "bg_video.mp4")
        val onHome = targetTransition > 0.5f
        return (onHome && useSeparateHomeVideo && homeFile.exists()) || (!lockFile.exists() && homeFile.exists())
    }

    private fun startSingleSlotVideoPlayer(slot: Int) {
        val lockFile = File(context.filesDir, "bg_video.mp4")
        val homeFile = File(context.filesDir, "home_video.mp4")

        val chosenSlot = if (slot == 1 && homeFile.exists()) 1 else if (lockFile.exists()) 0 else if (homeFile.exists()) 1 else -1
        if (chosenSlot == -1 || lockVideoSurface == null) {
            useVideoBg = false
            loadTextures()
            return
        }

        val videoFile = if (chosenSlot == 1) homeFile else lockFile
        val targetSurface = if (chosenSlot == 1) (homeVideoSurface ?: lockVideoSurface) else lockVideoSurface
        if (targetSurface == null || !targetSurface.isValid) return

        // Release previous player safely
        val prevMp = activeMediaPlayer
        activeMediaPlayer = null
        val myToken = ++videoSessionToken
        activeVideoSlot = chosenSlot
        isVideoPreparing = true
        videoFramesRenderedCount = 0
        videoPrepareStartedAtMs = SystemClock.uptimeMillis()
        videoResumedAtMs = videoPrepareStartedAtMs
        syncedVideoUptimeMs = 0L

        // CRITICAL UNIVERSAL FIX: Create & prepare MediaPlayer on Main Looper thread with session token
        mainHandler.post {
            if (prevMp != null) {
                try { prevMp.stop() } catch (_: Throwable) {}
                try { prevMp.release() } catch (_: Throwable) {}
            }
            if (myToken != videoSessionToken || !useVideoBg || activeVideoSlot != chosenSlot || !targetSurface.isValid) {
                if (myToken == videoSessionToken) isVideoPreparing = false
                return@post
            }
            try {
                val mp = MediaPlayer()
                try {
                    FileInputStream(videoFile).use { fis -> mp.setDataSource(fis.fd) }
                } catch (_: Throwable) {
                    mp.setDataSource(videoFile.absolutePath)
                }
                mp.setSurface(targetSurface)
                mp.isLooping = true
                mp.setVolume(0f, 0f)
                mp.setOnVideoSizeChangedListener { _, vw, vh ->
                    if (vw > 0 && vh > 0) {
                        if (chosenSlot == 1) { homeVideoW = vw; homeVideoH = vh }
                        else { lockVideoW = vw; lockVideoH = vh }
                        onRequestAnotherFrame?.invoke()
                    }
                }
                mp.setOnErrorListener { _, _, _ ->
                    isVideoPreparing = false
                    videoNeedsRecover = true
                    onRequestAnotherFrame?.invoke()
                    true
                }
                mp.setOnCompletionListener { player ->
                    try {
                        if (isSurfaceVisible && !isBatterySaverPaused) {
                            player.seekTo(0)
                            player.start()
                        }
                    } catch (_: Throwable) {
                        videoNeedsRecover = true
                    }
                }
                mp.setOnPreparedListener { player ->
                    if (myToken != videoSessionToken) {
                        try { player.release() } catch (_: Throwable) {}
                        return@setOnPreparedListener
                    }
                    isVideoPreparing = false
                    val now = SystemClock.uptimeMillis()
                    videoResumedAtMs = now
                    lastVideoFrameArrivalMs = now
                    syncedVideoUptimeMs = 0L
                    try {
                        if (isSurfaceVisible && !isBatterySaverPaused) {
                            player.start()
                        }
                    } catch (_: Throwable) {
                        videoNeedsRecover = true
                    }
                    onRequestAnotherFrame?.invoke()
                }
                activeMediaPlayer = mp
                mp.prepareAsync()
            } catch (_: Throwable) {
                isVideoPreparing = false
                activeMediaPlayer = null
                activeVideoSlot = -1
                videoNeedsRecover = true
                onRequestAnotherFrame?.invoke()
            }
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowMs = SystemClock.uptimeMillis()
        val dtMs = (nowMs - lastFrameMs).coerceIn(1L, 80L)
        lastFrameMs = nowMs

        if (needsReload) {
            if (useVideoBg) setupVideoPlayer() else { releaseVideo(); loadTextures() }
            needsReload = false
            needsVideoMaskReload = false
        } else if (needsVideoMaskReload && useVideoBg) {
            loadVideoMasks()
            needsVideoMaskReload = false
        }

        val fmt = if (ClockStyleRenderer.needsSecondTicks(clockConfig.style)) "HHmmss" else "HHmm"
        val currentKey = SimpleDateFormat(fmt, Locale.getDefault()).format(Date())
        if (needsClockRedraw || currentKey != lastTimeKey) {
            lastTimeKey = currentKey
            updateOverlayTextures()
            needsClockRedraw = false
        }

        val dur = transitionConfig.durationMs.coerceIn(200, 2000).toFloat()
        val step = dtMs / dur
        val tDiff = targetTransition - transitionProgress
        val animatingTrans = abs(tDiff) > 0.001f
        transitionProgress = if (abs(tDiff) <= step) targetTransition else transitionProgress + (if (tDiff > 0f) step else -step)

        val cDiff = targetClockAlpha - clockAlpha
        val animatingClock = abs(cDiff) > 0.01f
        clockAlpha = if (!animatingClock) targetClockAlpha else clockAlpha + cDiff * 0.38f

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val effectiveZoom = (1.0f + intensity * 1.45f).coerceIn(1.02f, 1.09f)

        if (useVideoBg) {
            val wantHome = shouldUseHomeVideoSlot()
            val desiredSlot = if (wantHome) 1 else 0

            if (isSurfaceVisible && isBatterySaverPaused) {
                try { if (activeMediaPlayer?.isPlaying == true) activeMediaPlayer?.pause() } catch (_: Throwable) {}
            } else if (isSurfaceVisible) {
                if (isVideoPreparing && (nowMs - videoPrepareStartedAtMs) > 3500L) {
                    isVideoPreparing = false
                    videoNeedsRecover = true
                }
                if (activeVideoSlot != desiredSlot && activeVideoSlot != -1) {
                    videoNeedsRecover = false
                    startSingleSlotVideoPlayer(desiredSlot)
                } else if (!isVideoPreparing && (videoNeedsRecover || activeMediaPlayer == null)) {
                    videoNeedsRecover = false
                    startSingleSlotVideoPlayer(desiredSlot)
                } else if (!isVideoPreparing) {
                    val mp = activeMediaPlayer
                    val isPlayingNow = try { mp?.isPlaying == true } catch (_: Throwable) { false }
                    if (!isPlayingNow && mp != null) {
                        videoResumedAtMs = nowMs
                        mainHandler.post {
                            try {
                                if (activeMediaPlayer === mp && isSurfaceVisible && !isBatterySaverPaused && !mp.isPlaying) {
                                    mp.start()
                                }
                            } catch (_: Throwable) {
                                videoNeedsRecover = true
                                onRequestAnotherFrame?.invoke()
                            }
                        }
                    } else if (
                        preventVideoPause &&
                        (nowMs - videoResumedAtMs) > 3500L &&
                        (nowMs - lastVideoFrameArrivalMs) > 3500L &&
                        (nowMs - lastWatchdogRecoverMs) > 5000L
                    ) {
                        // Frame-Heartbeat Watchdog: MediaCodec stalled after app exit/unlock -> rebuild cleanly!
                        lastWatchdogRecoverMs = nowMs
                        startSingleSlotVideoPlayer(desiredSlot)
                    }
                }
            }

            // Drain SurfaceTexture only when a new hardware video frame has arrived (zero stutter!)
            val useHomeSlot = activeVideoSlot == 1
            if (useHomeSlot) {
                if (homeVideoFrameAvailable) {
                    try { homeVideoSurfaceTexture?.updateTexImage(); videoFramesRenderedCount++ } catch (_: Throwable) {}
                    homeVideoFrameAvailable = false
                }
            } else {
                if (lockVideoFrameAvailable) {
                    try { lockVideoSurfaceTexture?.updateTexImage(); videoFramesRenderedCount++ } catch (_: Throwable) {}
                    lockVideoFrameAvailable = false
                }
            }

            val curTexId = if (useHomeSlot) homeVideoTexId else lockVideoTexId
            val curW = if (useHomeSlot) homeVideoW else lockVideoW
            val curH = if (useHomeSlot) homeVideoH else lockVideoH
            val crop = (if (useHomeSlot) homeVideoCrop else lockVideoCrop).clamped(curW, curH, screenRatio)
            val curRatio = crop.effectiveRatio(curW, curH)
            val vidOnHome = targetTransition > 0.5f

            GLES20.glUseProgram(videoProgram)
            val scaleX = if (curRatio > screenRatio) screenRatio / curRatio else 1f
            val scaleY = if (curRatio < screenRatio) curRatio / screenRatio else 1f
            val rad = Math.toRadians(-crop.rotDeg.toDouble())
            val cosA = kotlin.math.cos(rad).toFloat()
            val sinA = kotlin.math.sin(rad).toFloat()

            bindQuad(videoProgram)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uScale"), scaleX, scaleY)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uOffset"), tiltX, tiltY)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uIntensity"), intensity)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uZoom"), effectiveZoom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uCropZoom"), crop.zoom)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uCropPan"), crop.panX, crop.panY)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uCropRot"), cosA, sinA)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uCropFlip"), if (crop.flipH) -1f else 1f)
            val vidClockAlpha = if (vidOnHome) 1f else clockAlpha
            val vidBehindTex = if (vidOnHome) homeTextures[3] else lockTextures[3]
            val vidFrontTex = if (vidOnHome) homeTextures[4] else lockTextures[4]
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uClockAlpha"), vidClockAlpha)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, curTexId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uVideoBg"), 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, vidBehindTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uClock"), 1)
            val seq = if (useHomeSlot) homeVideoSeq else lockVideoSeq
            val texA = if (useHomeSlot) videoMaskTextures[2] else videoMaskTextures[0]
            val texB = if (useHomeSlot) videoMaskTextures[3] else videoMaskTextures[1]
            var hasCurMask = if (useHomeSlot) hasHomeVideoMask else hasLockVideoMask
            var maskBlend = 0f

            if (liveDepthEffectEnabled && dynamicVideoTracking && seq != null && seq.buffers.isNotEmpty()) {
                if (syncedVideoUptimeMs == 0L || (nowMs - syncedVideoUptimeMs) >= 400L) {
                    syncedVideoPosMs = try { (activeMediaPlayer?.currentPosition ?: 0).toLong() } catch (_: Throwable) { 0L }
                    syncedVideoUptimeMs = nowMs
                }
                val posMs = syncedVideoPosMs + (nowMs - syncedVideoUptimeMs) + 60L
                val (idx0, idx1, blend) = findSequenceFramePair(seq, posMs)
                if (seq.uploadedIdxA != idx0) {
                    uploadLuminanceSubImage(texA, seq.width, seq.height, seq.buffers[idx0])
                    seq.uploadedIdxA = idx0
                }
                if (idx1 != idx0 && seq.uploadedIdxB != idx1) {
                    uploadLuminanceSubImage(texB, seq.width, seq.height, seq.buffers[idx1])
                    seq.uploadedIdxB = idx1
                }
                hasCurMask = true
                maskBlend = if (idx1 == idx0) 0f else blend
            }

            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, vidFrontTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uFrontOverlay"), 2)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texA)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uVideoMask"), 3)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texB)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uVideoMaskNext"), 4)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uMaskBlend"), maskBlend)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uHasVideoMask"), if (hasCurMask) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uDepthEnabled"), if (liveDepthEffectEnabled) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uAntiShimmer"), if (antiShimmerEnabled) 1f else 0f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            // FPS pacing is handled lock-free inside SurfaceTexture.OnFrameAvailableListener (zero GL sleep!)
            return
        }

        if (!hasLockTextures) return

        val dualEnabled = useSeparateHome && hasHomeTextures

        if (!dualEnabled || transitionProgress <= 0.001f) {
            // Steady-state Lockscreen (or single-wallpaper mode)
            val isHomeFallback = !dualEnabled && targetTransition > 0.5f
            val ovAlpha = if (isHomeFallback) 1f else clockAlpha
            val bTex = if (isHomeFallback) homeTextures[3] else lockTextures[3]
            val fTex = if (isHomeFallback) homeTextures[4] else lockTextures[4]
            drawSingleScreen(lockTextures[0], lockTextures[1], lockTextures[2], bTex, fTex, lockRatio, effectiveZoom, ovAlpha)
        } else if (transitionProgress >= 0.999f) {
            // Steady-state Homescreen (full behind + front custom text depth!)
            drawSingleScreen(homeTextures[0], homeTextures[1], homeTextures[2], homeTextures[3], homeTextures[4], homeRatio, effectiveZoom, 1f)
        } else {
            // Active Lock -> Home Transition (8 samplers)
            GLES20.glUseProgram(dualProgram)
            bindQuad(dualProgram)
            val lScaleX = if (lockRatio > screenRatio) screenRatio / lockRatio else 1f
            val lScaleY = if (lockRatio < screenRatio) lockRatio / screenRatio else 1f
            val hScaleX = if (homeRatio > screenRatio) screenRatio / homeRatio else 1f
            val hScaleY = if (homeRatio < screenRatio) homeRatio / screenRatio else 1f

            GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uLockScale"), lScaleX, lScaleY)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uHomeScale"), hScaleX, hScaleY)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uOffset"), tiltX, tiltY)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uIntensity"), intensity)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uZoom"), effectiveZoom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uClockAlpha"), clockAlpha)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTrans"), transitionProgress)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTransMode"), transitionConfig.mode.toFloat())
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTransZoom"), transitionConfig.zoomAmount)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uTransSlide"), transitionConfig.slideX, transitionConfig.slideY)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTransBlur"), transitionConfig.blurStrength)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uDepthEnabled"), if (depthEffectEnabled) 1f else 0f)

            bindTex(dualProgram, 0, lockTextures[0], "uLockBg")
            bindTex(dualProgram, 1, lockTextures[1], "uLockPhoto")
            bindTex(dualProgram, 2, lockTextures[2], "uLockMask")
            bindTex(dualProgram, 3, lockTextures[3], "uLockBehind")
            bindTex(dualProgram, 4, homeTextures[0], "uHomeBg")
            bindTex(dualProgram, 5, homeTextures[1], "uHomePhoto")
            bindTex(dualProgram, 6, homeTextures[2], "uHomeMask")
            bindTex(dualProgram, 7, homeTextures[3], "uHomeBehind")

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        val isAnimNow = animatingTrans || animatingClock
        if (isAnimNow != wasAnimating) {
            wasAnimating = isAnimNow
            onAnimatingChanged?.invoke(isAnimNow)
        }
        if (isAnimNow) {
            onRequestAnotherFrame?.invoke()
        }
    }

    private fun drawSingleScreen(bg: Int, photo: Int, mask: Int, behind: Int, front: Int, ratio: Float, effectiveZoom: Float, ovAlpha: Float) {
        GLES20.glUseProgram(singleProgram)
        bindQuad(singleProgram)
        val scaleX = if (ratio > screenRatio) screenRatio / ratio else 1f
        val scaleY = if (ratio < screenRatio) ratio / screenRatio else 1f

        GLES20.glUniform2f(GLES20.glGetUniformLocation(singleProgram, "uScale"), scaleX, scaleY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(singleProgram, "uOffset"), tiltX, tiltY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(singleProgram, "uIntensity"), intensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(singleProgram, "uZoom"), effectiveZoom)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(singleProgram, "uOverlayAlpha"), ovAlpha)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(singleProgram, "uAntiShimmer"), if (antiShimmerEnabled) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(singleProgram, "uDepthEnabled"), if (depthEffectEnabled) 1f else 0f)

        bindTex(singleProgram, 0, bg, "uBg")
        bindTex(singleProgram, 1, photo, "uPhoto")
        bindTex(singleProgram, 2, mask, "uMask")
        bindTex(singleProgram, 3, behind, "uBehind")
        bindTex(singleProgram, 4, front, "uFront")

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun bindTex(prog: Int, unit: Int, texId: Int, uniformName: String) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, uniformName), unit)
    }

    private fun bindQuad(prog: Int) {
        val posLoc = GLES20.glGetAttribLocation(prog, "aPos")
        val texLoc = GLES20.glGetAttribLocation(prog, "aTexCoord")
        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
    }

    private fun setupVideoPlayer() {
        lockVideoCrop = VideoCropConfig.load(context, "lock")
        homeVideoCrop = VideoCropConfig.load(context, "home")
        loadVideoMasks()
        val wantHome = shouldUseHomeVideoSlot()
        startSingleSlotVideoPlayer(if (wantHome) 1 else 0)
    }

    private fun findSequenceFramePair(seq: VideoMaskSequence, rawPosMs: Long): Triple<Int, Int, Float> {
        val times = seq.timesMs
        val n = times.size
        if (n <= 1) return Triple(0, 0, 0f)
        val pos = if (seq.durationMs > 0L) (rawPosMs % seq.durationMs).coerceAtLeast(0L) else rawPosMs.coerceAtLeast(0L)
        if (pos <= times[0]) return Triple(0, 0, 0f)
        if (pos >= times[n - 1]) return Triple(n - 1, n - 1, 0f)

        var lo = 0
        var hi = n - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= pos) lo = mid else hi = mid
        }
        val span = (times[hi] - times[lo]).coerceAtLeast(1L)
        val blend = ((pos - times[lo]).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        return Triple(lo, hi, blend)
    }

    private fun allocateLuminanceTexture(texId: Int, w: Int, h: Int, initial: ByteBuffer) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        initial.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, w, h, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, initial)
    }

    private fun uploadLuminanceSubImage(texId: Int, w: Int, h: Int, buf: ByteBuffer) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        buf.position(0)
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, buf)
    }

    private fun bitmapToLuminanceBuffer(bmp: Bitmap): ByteBuffer {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val buf = ByteBuffer.allocateDirect(w * h).order(ByteOrder.nativeOrder())
        for (i in pixels.indices) {
            buf.put(((pixels[i] shr 16) and 0xFF).toByte())
        }
        buf.position(0)
        return buf
    }

    private fun loadSequenceForTarget(target: String, texA: Int, texB: Int): VideoMaskSequence? {
        val seqDir = DepthGenerator.getVideoFramesDir(context, target)
        val metaFile = File(seqDir, "meta.txt")
        if (!metaFile.exists() || File(seqDir, "manual_override.flag").exists()) return null

        return try {
            val props = HashMap<String, String>()
            metaFile.readLines().forEach { line ->
                val eq = line.indexOf('=')
                if (eq > 0) props[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
            val durationMs = props["durationMs"]?.toLongOrNull() ?: 3000L
            val times = (props["times"] ?: "").split(",").mapNotNull { it.trim().toLongOrNull() }.toLongArray()
            if (times.isEmpty()) return null

            val buffers = ArrayList<ByteBuffer>(times.size)
            val validTimes = ArrayList<Long>(times.size)
            var seqW = props["width"]?.toIntOrNull() ?: 0
            var seqH = props["height"]?.toIntOrNull() ?: 0
            val binFile = File(seqDir, "masks.bin")

            if (binFile.exists() && seqW > 0 && seqH > 0) {
                val frameBytes = seqW * seqH
                val rawAll = binFile.readBytes()
                val availFrames = min(times.size, rawAll.size / frameBytes)
                for (i in 0 until availFrames) {
                    val bb = ByteBuffer.allocateDirect(frameBytes).order(ByteOrder.nativeOrder())
                    bb.put(rawAll, i * frameBytes, frameBytes)
                    bb.position(0)
                    buffers.add(bb)
                    validTimes.add(times[i])
                }
            } else {
                for (i in times.indices) {
                    val f = File(seqDir, String.format(java.util.Locale.US, "mask_%02d.png", i))
                    if (!f.exists()) continue
                    val rawBmp = BitmapFactory.decodeFile(f.absolutePath) ?: continue
                    val bmp = if (seqW == 0) {
                        seqW = rawBmp.width
                        seqH = rawBmp.height
                        rawBmp
                    } else if (rawBmp.width != seqW || rawBmp.height != seqH) {
                        Bitmap.createScaledBitmap(rawBmp, seqW, seqH, true).also { rawBmp.recycle() }
                    } else {
                        rawBmp
                    }
                    buffers.add(bitmapToLuminanceBuffer(bmp))
                    validTimes.add(times[i])
                    bmp.recycle()
                }
            }

            if (buffers.isEmpty() || seqW <= 0 || seqH <= 0) return null

            allocateLuminanceTexture(texA, seqW, seqH, buffers[0])
            allocateLuminanceTexture(texB, seqW, seqH, buffers[min(1, buffers.size - 1)])

            VideoMaskSequence(
                width = seqW,
                height = seqH,
                durationMs = durationMs,
                timesMs = validTimes.toLongArray(),
                buffers = buffers.toTypedArray(),
                uploadedIdxA = 0,
                uploadedIdxB = min(1, buffers.size - 1)
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun triggerBackgroundVideoSeqBuild(target: String) {
        val videoFile = File(context.filesDir, if (target == "home") "home_video.mp4" else "bg_video.mp4")
        if (!videoFile.exists()) return
        val seqDir = DepthGenerator.getVideoFramesDir(context, target)
        if (File(seqDir, "meta.txt").exists() || File(seqDir, "manual_override.flag").exists()) return

        if (target == "home") {
            if (isBuildingHomeSeq) return
            isBuildingHomeSeq = true
        } else {
            if (isBuildingLockSeq) return
            isBuildingLockSeq = true
        }

        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val ok = DepthGenerator.generateVideoDepthMask(context, videoFile, target)
                if (ok) {
                    needsVideoMaskReload = true
                    onRequestAnotherFrame?.invoke()
                }
            } catch (_: Throwable) {
            } finally {
                if (target == "home") isBuildingHomeSeq = false else isBuildingLockSeq = false
            }
        }
    }

    private fun loadVideoMasks() {
        val maxTexDim = AppThemeConfig.getMaxTextureDim(context)

        // 1) Load static fallback keyframe mask into videoMaskTextures[0]
        val lockMaskFile = File(context.filesDir, "lock_video_depth.png")
        val lockBmp = decodeForTexture(lockMaskFile, maxTexDim, useRgb565 = false)
        if (lockBmp != null) {
            uploadMaskTexture(videoMaskTextures[0], lockBmp)
            lockBmp.recycle()
            hasLockVideoMask = true
        } else {
            hasLockVideoMask = false
        }

        // 2) Load multi-keyframe dynamic motion sequence for Lock Video (or build in background if missing)
        lockVideoSeq = if (dynamicVideoTracking) loadSequenceForTarget("lock", videoMaskTextures[0], videoMaskTextures[1]) else null
        if (liveDepthEffectEnabled && dynamicVideoTracking && lockVideoSeq == null) {
            triggerBackgroundVideoSeqBuild("lock")
        }

        // 3) Load static fallback keyframe mask into videoMaskTextures[2]
        val homeMaskFile = File(context.filesDir, "home_video_depth.png")
        val homeBmp = decodeForTexture(homeMaskFile, maxTexDim, useRgb565 = false)
        if (homeBmp != null) {
            uploadMaskTexture(videoMaskTextures[2], homeBmp)
            homeBmp.recycle()
            hasHomeVideoMask = true
        } else {
            hasHomeVideoMask = false
        }

        // 4) Load multi-keyframe dynamic motion sequence for Home Video (or build in background if missing)
        homeVideoSeq = if (dynamicVideoTracking) loadSequenceForTarget("home", videoMaskTextures[2], videoMaskTextures[3]) else null
        if (liveDepthEffectEnabled && dynamicVideoTracking && homeVideoSeq == null) {
            triggerBackgroundVideoSeqBuild("home")
        }
    }

    private fun updateOverlayTextures() {
        val lowRam = AppThemeConfig.isLowRamMode(context)
        val cw = AppThemeConfig.getOverlayWidth(context)
        val ch = (cw / screenRatio).toInt().coerceIn(320, if (lowRam) (cw * 2.4f).toInt().coerceAtMost(1680) else (cw * 2.6f).toInt().coerceAtMost(3400))
        val lockTexts = CustomTextStore.load(context, if (useVideoBg) "live_lock" else "lock")
        val homeTexts = CustomTextStore.load(context, if (useVideoBg) "live_home" else "home")

        // Lockscreen Behind & Front
        renderOverlayToTex(lockTextures[3], cw, ch) { c ->
            ClockStyleRenderer.drawLayer(c, cw, ch, clockConfig, behindPass = true, context = context, textItems = lockTexts)
        }
        renderOverlayToTex(lockTextures[4], cw, ch) { c ->
            ClockStyleRenderer.drawLayer(c, cw, ch, clockConfig, behindPass = false, context = context, textItems = lockTexts)
        }

        // Homescreen Behind & Front: draws full 3D Clock Face + Custom Texts when showOnHome is ON!
        if (clockConfig.enabled && clockConfig.showOnHome) {
            renderOverlayToTex(homeTextures[3], cw, ch) { c ->
                ClockStyleRenderer.drawLayer(c, cw, ch, clockConfig, behindPass = true, context = context, textItems = homeTexts)
            }
            renderOverlayToTex(homeTextures[4], cw, ch) { c ->
                ClockStyleRenderer.drawLayer(c, cw, ch, clockConfig, behindPass = false, context = context, textItems = homeTexts)
            }
        } else if (homeTexts.isEmpty()) {
            renderOverlayToTex(homeTextures[3], 4, 4) {}
            renderOverlayToTex(homeTextures[4], 4, 4) {}
        } else {
            renderOverlayToTex(homeTextures[3], cw, ch) { c ->
                ClockStyleRenderer.drawTextOnlyLayer(c, cw, ch, homeTexts, clockConfig.customFontPath, behindPass = true)
            }
            renderOverlayToTex(homeTextures[4], cw, ch) { c ->
                ClockStyleRenderer.drawTextOnlyLayer(c, cw, ch, homeTexts, clockConfig.customFontPath, behindPass = false)
            }
        }
    }

    private fun renderOverlayToTex(texId: Int, cw: Int, ch: Int, drawBlock: (Canvas) -> Unit) {
        val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)
        try { drawBlock(canvas) } catch (_: Exception) {}
        uploadTexture(texId, bmp, useMipmap = false)
        bmp.recycle()
    }

    private fun decodeForTexture(file: File, maxDim: Int, useRgb565: Boolean): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = if (useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val curMax = kotlin.math.max(decoded.width, decoded.height)
        return if (curMax > maxDim) {
            val s = maxDim.toFloat() / curMax
            val scaled = Bitmap.createScaledBitmap(
                decoded,
                kotlin.math.max(1, (decoded.width * s).toInt()),
                kotlin.math.max(1, (decoded.height * s).toInt()),
                true
            )
            if (scaled !== decoded) decoded.recycle()
            scaled
        } else {
            decoded
        }
    }

    private fun loadTextures() {
        val useRgb565 = AppThemeConfig.useRgb565Textures(context)
        val maxTexDim = AppThemeConfig.getMaxTextureDim(context)
        val useMipmap = antiShimmerEnabled && !useRgb565

        val photoFile = File(context.filesDir, "photo.png")
        val depthFile = File(context.filesDir, "depth.png")
        val bgFile = File(context.filesDir, "bg.png")
        if (photoFile.exists() && depthFile.exists()) {
            val photoBmp = decodeForTexture(photoFile, maxTexDim, useRgb565 = useRgb565)
            val depthBmp = decodeForTexture(depthFile, maxTexDim, useRgb565 = false)
            val bgBmp = decodeForTexture(bgFile, maxTexDim, useRgb565 = useRgb565)
            if (photoBmp != null && depthBmp != null) {
                lockRatio = photoBmp.width.toFloat() / photoBmp.height.toFloat()
                uploadTexture(lockTextures[0], bgBmp ?: photoBmp, useMipmap = useMipmap)
                uploadTexture(lockTextures[1], photoBmp, useMipmap = useMipmap)
                uploadMaskTexture(lockTextures[2], depthBmp)
                hasLockTextures = true
            }
            bgBmp?.recycle(); photoBmp?.recycle(); depthBmp?.recycle()
        } else hasLockTextures = false

        // Skip decoding & uploading Home textures completely when Single Mode is active (saves ~35-50MB VRAM!)
        if (!useSeparateHome) {
            hasHomeTextures = false
            return
        }

        val hPhotoFile = File(context.filesDir, "home_photo.png")
        val hDepthFile = File(context.filesDir, "home_depth.png")
        val hBgFile = File(context.filesDir, "home_bg.png")
        if (hPhotoFile.exists() && hDepthFile.exists()) {
            val hp = decodeForTexture(hPhotoFile, maxTexDim, useRgb565 = useRgb565)
            val hd = decodeForTexture(hDepthFile, maxTexDim, useRgb565 = false)
            val hb = decodeForTexture(hBgFile, maxTexDim, useRgb565 = useRgb565)
            if (hp != null && hd != null) {
                homeRatio = hp.width.toFloat() / hp.height.toFloat()
                uploadTexture(homeTextures[0], hb ?: hp, useMipmap = useMipmap)
                uploadTexture(homeTextures[1], hp, useMipmap = useMipmap)
                uploadMaskTexture(homeTextures[2], hd)
                hasHomeTextures = true
            } else hasHomeTextures = false
            hb?.recycle(); hp?.recycle(); hd?.recycle()
        } else hasHomeTextures = false
    }

    private fun uploadMaskTexture(texId: Int, bmp: Bitmap) {
        if (!liteMaskRam && !AppThemeConfig.isLowRamMode(context)) {
            uploadTexture(texId, bmp, useMipmap = false)
            return
        }
        // Single-channel GL_LUMINANCE (4x smaller GPU RAM, zero visual quality loss, readable via .r in GLSL)
        val w = bmp.width; val h = bmp.height; val n = w * h
        val px = IntArray(n); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val buf = ByteBuffer.allocateDirect(n)
        for (i in 0 until n) buf.put(Color.red(px[i]).toByte())
        buf.position(0)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, w, h, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
    }

    private fun uploadTexture(texId: Int, bmp: Bitmap, useMipmap: Boolean) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        val canMip = useMipmap && (supportsNpotMipmap || (isPow2(bmp.width) && isPow2(bmp.height)))
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (canMip) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        if (canMip) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
    }

    private fun isPow2(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0

    private fun compileShader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code); GLES20.glCompileShader(shader)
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
