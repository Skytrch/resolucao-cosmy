package com.cosmy.resolucao;

import android.content.Context;
import android.opengl.GLES20;

import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.GlProgram;
import androidx.media3.common.util.GlUtil;
import androidx.media3.common.util.Size;
import androidx.media3.effect.BaseGlShaderProgram;
import androidx.media3.effect.GlEffect;
import androidx.media3.effect.GlShaderProgram;

import org.json.JSONArray;
import org.json.JSONObject;

/** Compositor GPU: proporção, fundo, zoom, cor, nitidez, vinheta, moldura. */
public class CosmyEffect implements GlEffect {
    final float[] m = new float[9];
    final float[] o = new float[3];
    final float[] bgc = new float[3];
    final float[] fc = new float[3];
    float k, vig, glow, bars, frame, ratio, zoom, px, py, bgMode;

    public CosmyEffect(JSONObject d) {
        fill(d.optJSONArray("m"), m);
        fill(d.optJSONArray("o"), o);
        fill(d.optJSONArray("bgCol"), bgc);
        fill(d.optJSONArray("frameCol"), fc);
        k = (float) d.optDouble("k", 0);
        vig = (float) d.optDouble("vig", 0);
        glow = (float) d.optDouble("glow", 0);
        bars = (float) d.optDouble("bars", 0);
        frame = (float) d.optDouble("frame", 0);
        ratio = (float) d.optDouble("ratio", 0);
        zoom = (float) d.optDouble("zoom", 1);
        px = (float) d.optDouble("px", 0);
        py = (float) d.optDouble("py", 0);
        bgMode = (float) d.optDouble("bgMode", 0);
    }

    private static void fill(JSONArray a, float[] out) {
        if (a == null) return;
        for (int i = 0; i < out.length; i++) out[i] = (float) a.optDouble(i, 0);
    }

    static int[] outSize(int w, int h, float ratio) {
        if (ratio <= 0f) return new int[]{w + (w & 1), h + (h & 1)};
        int base = Math.min(w, h);
        int ow, oh;
        if (ratio >= 1f) { oh = base; ow = Math.round(oh * ratio); }
        else { ow = base; oh = Math.round(ow / ratio); }
        return new int[]{ow + (ow & 1), oh + (oh & 1)};
    }

    @Override
    public GlShaderProgram toGlShaderProgram(Context context, boolean useHdr) throws VideoFrameProcessingException {
        return new Program(useHdr, this);
    }

    private static final String VERT =
        "attribute vec4 aFramePosition;\n" +
        "varying vec2 vTexSamplingCoord;\n" +
        "void main() {\n" +
        "  gl_Position = aFramePosition;\n" +
        "  vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5;\n" +
        "}\n";

    private static final String FRAG =
        "precision highp float;\n" +
        "uniform sampler2D uTexSampler;\n" +
        "uniform vec2 uIn;\n" +
        "uniform vec2 uOut;\n" +
        "uniform vec2 uTexel;\n" +
        "uniform float uZoom;\n" +
        "uniform vec2 uPan;\n" +
        "uniform float uBgMode;\n" +
        "uniform vec3 uBgColor;\n" +
        "uniform mat3 uM;\n" +
        "uniform vec3 uO;\n" +
        "uniform float uK;\n" +
        "uniform float uVig;\n" +
        "uniform float uGlow;\n" +
        "uniform float uBars;\n" +
        "uniform float uFrame;\n" +
        "uniform vec3 uFrameCol;\n" +
        "varying vec2 vTexSamplingCoord;\n" +
        "vec3 fx(vec2 q) { return clamp(uM * texture2D(uTexSampler, q).rgb + uO, 0.0, 1.0); }\n" +
        "void main() {\n" +
        "  vec2 uv = vTexSamplingCoord;\n" +
        "  vec2 p = uv * uOut;\n" +
        "  float sc = min(uOut.x / uIn.x, uOut.y / uIn.y) * uZoom;\n" +
        "  vec2 vs = uIn * sc;\n" +
        "  vec2 c = uOut * 0.5 + vec2(uPan.x * uOut.x, -uPan.y * uOut.y);\n" +
        "  vec2 q = (p - c) / vs + 0.5;\n" +
        "  vec3 col;\n" +
        "  if (q.x >= 0.0 && q.x <= 1.0 && q.y >= 0.0 && q.y <= 1.0) {\n" +
        "    col = fx(q);\n" +
        "    if (uK > 0.0) {\n" +
        "      vec3 n = fx(q + vec2(uTexel.x, 0.0)) + fx(q - vec2(uTexel.x, 0.0)) + fx(q + vec2(0.0, uTexel.y)) + fx(q - vec2(0.0, uTexel.y));\n" +
        "      col = clamp(col * (1.0 + 4.0 * uK) - uK * n, 0.0, 1.0);\n" +
        "    }\n" +
        "    if (uGlow > 0.0) {\n" +
        "      vec3 g = vec3(0.0);\n" +
        "      for (int i = 0; i < 12; i++) {\n" +
        "        float a = float(i) * 2.39996;\n" +
        "        float r = sqrt((float(i) + 0.5) / 12.0) * 0.02;\n" +
        "        g += fx(clamp(q + r * vec2(cos(a), sin(a)), 0.0, 1.0));\n" +
        "      }\n" +
        "      g /= 12.0;\n" +
        "      col = 1.0 - (1.0 - col) * (1.0 - g * 0.4);\n" +
        "    }\n" +
        "  } else if (uBgMode < 0.5) {\n" +
        "    float s2 = max(uOut.x / uIn.x, uOut.y / uIn.y);\n" +
        "    vec2 q2 = (p - uOut * 0.5) / (uIn * s2) + 0.5;\n" +
        "    vec3 g = vec3(0.0);\n" +
        "    for (int i = 0; i < 24; i++) {\n" +
        "      float a = float(i) * 2.39996;\n" +
        "      float r = sqrt((float(i) + 0.5) / 24.0) * 0.07;\n" +
        "      g += texture2D(uTexSampler, clamp(q2 + r * vec2(cos(a), sin(a)), 0.0, 1.0)).rgb;\n" +
        "    }\n" +
        "    col = g / 24.0 * 0.7;\n" +
        "  } else {\n" +
        "    col = uBgColor;\n" +
        "  }\n" +
        "  if (uVig > 0.0) {\n" +
        "    float mn = min(uOut.x, uOut.y);\n" +
        "    float mx = max(uOut.x, uOut.y);\n" +
        "    float d = length(p - uOut * 0.5);\n" +
        "    float t = clamp((d - 0.25 * mn) / (0.7 * mx - 0.25 * mn), 0.0, 1.0);\n" +
        "    col = mix(col, vec3(0.078, 0.0, 0.157), t * 0.75);\n" +
        "  }\n" +
        "  if (uBars > 0.0 && (uv.y < 0.11 || uv.y > 0.89)) col = vec3(0.0);\n" +
        "  if (uFrame > 0.0) {\n" +
        "    float w = uFrame * min(uOut.x, uOut.y);\n" +
        "    float e = min(min(p.x, uOut.x - p.x), min(p.y, uOut.y - p.y));\n" +
        "    if (e < w) col = uFrameCol;\n" +
        "  }\n" +
        "  gl_FragColor = vec4(col, 1.0);\n" +
        "}\n";

    static class Program extends BaseGlShaderProgram {
        private final GlProgram gl;
        private final CosmyEffect e;
        private int inW = 1, inH = 1, outW = 1, outH = 1;

        Program(boolean useHdr, CosmyEffect e) throws VideoFrameProcessingException {
            super(useHdr, 1);
            this.e = e;
            try {
                gl = new GlProgram(VERT, FRAG);
            } catch (GlUtil.GlException ex) {
                throw new VideoFrameProcessingException(ex);
            }
        }

        @Override
        public Size configure(int inputWidth, int inputHeight) {
            inW = inputWidth;
            inH = inputHeight;
            int[] s = outSize(inputWidth, inputHeight, e.ratio);
            outW = s[0];
            outH = s[1];
            return new Size(outW, outH);
        }

        @Override
        public void drawFrame(int inputTexId, long presentationTimeUs) throws VideoFrameProcessingException {
            try {
                gl.use();
                gl.setSamplerTexIdUniform("uTexSampler", inputTexId, 0);
                gl.setFloatsUniform("uIn", new float[]{inW, inH});
                gl.setFloatsUniform("uOut", new float[]{outW, outH});
                gl.setFloatsUniform("uTexel", new float[]{1f / inW, 1f / inH});
                gl.setFloatUniform("uZoom", e.zoom);
                gl.setFloatsUniform("uPan", new float[]{e.px, e.py});
                gl.setFloatUniform("uBgMode", e.bgMode);
                gl.setFloatsUniform("uBgColor", e.bgc);
                gl.setFloatsUniform("uM", e.m);
                gl.setFloatsUniform("uO", e.o);
                gl.setFloatUniform("uK", e.k);
                gl.setFloatUniform("uVig", e.vig);
                gl.setFloatUniform("uGlow", e.glow);
                gl.setFloatUniform("uBars", e.bars);
                gl.setFloatUniform("uFrame", e.frame);
                gl.setFloatsUniform("uFrameCol", e.fc);
                gl.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE);
                gl.bindAttributesAndUniforms();
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            } catch (GlUtil.GlException ex) {
                throw new VideoFrameProcessingException(ex, presentationTimeUs);
            }
        }

        @Override
        public void release() throws VideoFrameProcessingException {
            super.release();
            try {
                gl.delete();
            } catch (GlUtil.GlException ex) {
                throw new VideoFrameProcessingException(ex);
            }
        }
    }
}
