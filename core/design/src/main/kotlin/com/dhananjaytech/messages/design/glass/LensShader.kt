package com.dhananjaytech.messages.design.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/** Where the lens is, in pixels of the layer it bends. [lift] is 0 at rest and 1 under a sliding finger. */
internal class LensFrame(val x: Float, val y: Float, val halfWidth: Float, val halfHeight: Float, val lift: Float)

/**
 * The glass lens over the bar, adapted from SpendSense: it magnifies what is under it, squeezes it toward the rim so it
 * meets the bar without a seam, splits colour a little and catches light on its top edge. Android 13 and later.
 */
internal class LensShader private constructor(private val shader: Any) {
    fun effect(lens: LensFrame, zoom: Float, split: Float, shadow: Float, edge: Float, light: Boolean): RenderEffect? =
        if (Build.VERSION.SDK_INT < 33) null else Api33.effect(shader, lens, zoom, split, shadow, edge, light)

    companion object {
        /** Null below Android 13, or when the phone cannot compile the shader. */
        fun createOrNull(): LensShader? =
            if (Build.VERSION.SDK_INT < 33) null else runCatching { LensShader(Api33.create()) }.getOrNull()
    }

    @RequiresApi(33)
    private object Api33 {
        fun create(): Any = RuntimeShader(Agsl)

        fun effect(shader: Any, lens: LensFrame, zoom: Float, split: Float, shadow: Float, edge: Float, light: Boolean): RenderEffect {
            shader as RuntimeShader
            shader.setFloatUniform("uCenter", lens.x, lens.y)
            shader.setFloatUniform("uHalf", lens.halfWidth, lens.halfHeight)
            shader.setFloatUniform("uLift", lens.lift)
            shader.setFloatUniform("uZoom", zoom)
            shader.setFloatUniform("uRim", lens.halfHeight * 0.55f)
            shader.setFloatUniform("uSplit", split)
            shader.setFloatUniform("uShadow", shadow)
            shader.setFloatUniform("uEdge", edge)
            shader.setFloatUniform("uLight", if (light) 1f else 0f)
            return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        }
    }
}

private const val Agsl = """
uniform shader content;
uniform float2 uCenter;
uniform float2 uHalf;
uniform float uLift;
uniform float uZoom;
uniform float uRim;
uniform float uSplit;
uniform float uShadow;
uniform float uEdge;
uniform float uLight;

float sdCapsule(float2 p, float2 h) {
    float r = h.y;
    float2 q = abs(p) - h + float2(r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float2 capsuleNormal(float2 p, float2 h) {
    float qx = abs(p.x) - h.x + h.y;
    if (qx > 0.0) {
        float2 v = float2(qx * sign(p.x), p.y);
        float len = length(v);
        if (len > 0.0001) { return v / len; }
        return float2(sign(p.x), 0.0);
    }
    return float2(0.0, p.y < 0.0 ? -1.0 : 1.0);
}

half4 main(float2 coord) {
    float2 p = coord - uCenter;
    float d = sdCapsule(p, uHalf);
    float4 outside = float4(content.eval(coord));
    if (d > uShadow) { return half4(outside); }
    float2 n = capsuleNormal(p, uHalf);

    float shade = (1.0 - smoothstep(0.0, uShadow, max(d, 0.0))) * max(n.y, 0.0) * 0.22 * uLift;
    outside = float4(outside.rgb * (1.0 - shade), outside.a);
    if (d > 0.75) { return half4(outside); }

    float depth = clamp(-d / uRim, 0.0, 1.0);
    float inner = depth * depth * (3.0 - 2.0 * depth);
    float2 base = uCenter + p * mix(1.0, 1.0 / (1.0 + uZoom * uLift), inner);
    float2 split = n * (uSplit * uLift * (1.0 - inner) * mix(1.0, 0.5, uLight));
    float4 c = float4(content.eval(base));
    c.r = float(content.eval(base - split).r);
    c.b = float(content.eval(base + split).b);

    float facing = dot(n, normalize(float2(-0.45, -1.0)));
    float band = 1.0 - smoothstep(0.0, uRim * 0.5, -d);
    float spec = band * (0.16 + 0.84 * pow(max(facing, 0.0), 4.0) + 0.4 * pow(max(-facing, 0.0), 4.0));
    float glow = spec * uLift * mix(0.85, 0.55, uLight);
    c = c + (float4(1.0) - c) * glow;
    c = c + (float4(1.0) - c) * (0.035 * uLift * (1.0 - uLight));
    float ink = uLight * uLift * 0.24 * (1.0 - smoothstep(0.0, uEdge, -d));
    c = float4(c.rgb * (1.0 - ink), c.a + (1.0 - c.a) * ink);

    return half4(mix(c, outside, smoothstep(-0.75, 0.75, d)));
}
"""
