package me.bubblespark.tidilo.ui.components

import me.bubblespark.tidilo.config.BackgroundMotion

/** The AGSL program for this motion, or null when nothing moves. */
internal val BackgroundMotion.shader: String?
    get() = when (this) {
        BackgroundMotion.NONE -> null
        BackgroundMotion.AURORA -> SHADER_HEAD + AURORA + SHADER_MAIN
        BackgroundMotion.LIQUID -> SHADER_HEAD + LIQUID + SHADER_MAIN
        BackgroundMotion.WATER -> SHADER_HEAD + WATER + SHADER_MAIN
        BackgroundMotion.STARDUST -> SHADER_HEAD + STARDUST + SHADER_MAIN
        BackgroundMotion.RAYS -> SHADER_HEAD + RAYS + SHADER_MAIN
    }

/**
 * Uniforms and noise shared by every motion. Each motion defines `effect(p)`, where p is the position in
 * screen widths from the top-left corner, and returns a mix of the three colors with its amount in alpha.
 */
private const val SHADER_HEAD = """
uniform float2 resolution;
uniform float time;
uniform float strength;
uniform float light;
uniform float3 colorA;
uniform float3 colorB;
uniform float3 colorC;
uniform float3 canvas;

// Every step stays a whole number below 2^24, which a float holds exactly. Neighboring cells work out the
// same corner separately, so a hash that rounds shows hard edges on GPUs that round the two differently.
float wrap(float x) { return x - 289.0 * floor((x + 0.5) / 289.0); }
float scramble(float x) { return wrap((x * 34.0 + 10.0) * x); }

/** A random value from 0 to 1 for the whole-number cell p. */
float hash(float2 p) { return scramble(wrap(scramble(wrap(p.x)) + wrap(p.y))) / 288.0; }

float2 hash2(float2 p) { return float2(hash(p), hash(p + float2(37.0, 17.0))); }

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    return mix(
        mix(hash(i), hash(i + float2(1, 0)), f.x),
        mix(hash(i + float2(0, 1)), hash(i + float2(1, 1)), f.x),
        f.y
    );
}

float layered(float2 p) {
    float amount = 0.5;
    float sum = 0.0;
    for (int i = 0; i < 4; i++) {
        sum += amount * noise(p);
        p = float2x2(1.6, 1.2, -1.2, 1.6) * p + 3.7;
        amount *= 0.5;
    }
    return sum / 0.9375;
}
"""

/** Three curtains of light in the upper part of the screen, each with fine vertical rays. */
private const val AURORA = """
float4 effect(float2 p) {
    float3 color = float3(0.0);
    float total = 0.0;
    for (int i = 0; i < 3; i++) {
        float n = float(i);
        float x = p.x * (1.1 + n * 0.35) + n * 4.0;
        float edge = 0.30 + n * 0.17 + (layered(float2(x * 1.2 + time * 0.05, time * 0.07 + n)) - 0.5) * 0.62;
        float ray = 0.45 + 0.55 * noise(float2(x * 9.0 + layered(float2(x * 2.0, time * 0.12)) * 5.0, time * 0.22 + n * 3.0));
        float d = edge - p.y;
        float amount = smoothstep(-0.05, 0.035, d) * exp(-max(d, 0.0) * 3.6) * ray;
        color += amount * (i == 0 ? colorA : (i == 1 ? colorB : colorC));
        total += amount;
    }
    return float4(color / max(total, 0.001), min(total, 1.0));
}
"""

/** Large areas of color that fold into each other across the whole screen. */
private const val LIQUID = """
float soft(float2 p) { return (noise(p) + 0.35 * noise(p * 2.1 + 4.3)) / 1.35; }

float4 effect(float2 p) {
    float2 q = float2(soft(p * 1.5 + time * 0.09), soft(p * 1.5 + 5.2 - time * 0.08));
    float amount = soft(p * 1.2 + 2.2 * q + time * 0.05);
    float3 color = mix(colorA, colorB, smoothstep(0.42, 0.56, q.x));
    color = mix(color, colorC, smoothstep(0.51, 0.63, q.y));
    return float4(color, smoothstep(0.37, 0.59, amount));
}
"""

/** Two nets of light over a slow glow, as on the floor of a pool. */
private const val WATER = """
// Small on the line between two drifting points, larger inside a cell.
float cells(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    // Points outside the nine cells below are at least this far away. Without the limit, one that is nearer
    // than all but one of the points found shows as a break at the cell border.
    float nearest = 1.08;
    float second = 1.08;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            float2 g = float2(float(x), float(y));
            float2 point = 0.5 + 0.42 * sin(time * 0.55 + 6.283 * hash2(i + g));
            float d = length(g + point - f);
            if (d < nearest) {
                second = nearest;
                nearest = d;
            } else if (d < second) {
                second = d;
            }
        }
    }
    return second - nearest;
}

float4 effect(float2 p) {
    float2 warp = float2(layered(p * 2.0 + time * 0.08), layered(p * 2.0 + 9.0 - time * 0.07)) * 0.7;
    float wide = exp(-cells(p * 3.2 + warp) * 7.5);
    float fine = exp(-cells(p * 5.1 - warp + 3.0) * 9.0);
    float glow = layered(p * 1.2 + time * 0.05);
    float3 color = mix(mix(colorA, colorB, min(glow * 1.3, 1.0)), colorC, fine * 0.6);
    float amount = 0.26 * glow + 0.80 * wide * (0.3 + glow) + 0.34 * fine * glow;
    return float4(color, clamp(amount, 0.0, 1.0) * mix(1.0, 0.62, min(p.y * 0.5, 1.0)));
}
"""

/** Three depths of small lights that twinkle and rise through a faint haze. */
private const val STARDUST = """
float4 effect(float2 p) {
    float haze = smoothstep(0.42, 0.85, layered(p * 1.3 + time * 0.025)) * 0.5;
    float3 color = mix(colorA, colorB, smoothstep(0.4, 0.7, layered(p * 1.7 + 4.0)));
    float stars = 0.0;
    for (int i = 0; i < 3; i++) {
        float n = float(i);
        float2 u = p * (6.0 + n * 5.0) + float2(time * 0.05 * (n + 1.0), time * 0.16 * (1.0 + n * 0.5));
        float2 id = floor(u);
        float2 random = hash2(id + n * 17.0);
        float2 center = 0.2 + 0.6 * random;
        float d = length(fract(u) - center);
        float present = step(0.52, hash(id + n * 5.0 + 101.0));
        float twinkle = 0.45 + 0.55 * sin(time * (0.6 + random.x * 1.4) + random.y * 6.28);
        float radius = 0.05 + 0.09 * random.x;
        // Each cell draws only its own star, so a glow that reaches past the cell would be cut off straight.
        float2 room = min(center, 1.0 - center);
        float glow = min(radius * 3.6, min(room.x, room.y));
        float light = 1.0 - smoothstep(0.0, radius, d) + 0.28 * (1.0 - smoothstep(0.0, glow, d));
        stars += present * max(twinkle, 0.0) * light;
    }
    stars = min(stars, 1.0);
    return float4(mix(color, colorC, stars * 0.7), clamp(haze + stars * 0.9, 0.0, 1.0));
}
"""

/** Rays that fan out from beyond the top right corner. */
private const val RAYS = """
float4 effect(float2 p) {
    float2 d = p - float2(1.12 + 0.06 * sin(time * 0.13), -0.12);
    float angle = atan(d.y, -d.x);
    float distance = length(d);
    float rays = noise(float2(angle * 6.0 + time * 0.10, time * 0.05)) * 0.65
        + noise(float2(angle * 15.0 - time * 0.13, 2.0)) * 0.45;
    rays = smoothstep(0.28, 0.9, rays) * exp(-distance * 0.62);
    float glow = exp(-distance * 2.1) * 0.6;
    float3 color = mix(colorA, colorB, smoothstep(0.3, 1.2, angle + 0.25 * sin(time * 0.1)));
    return float4(mix(color, colorC, glow * 0.6), clamp(rays * 1.25 + glow, 0.0, 1.0));
}
"""

/** Puts the effect on the canvas (`backgroundAt` repeats this math) and dithers by one level against banding. */
private const val SHADER_MAIN = """
half4 main(float2 position) {
    float4 e = effect(position / resolution.x);
    float amount = e.a * strength;
    float3 color = light > 0.5
        ? mix(canvas, mix(e.rgb, float3(1.0), 0.12), amount)
        : canvas + e.rgb * amount;
    color += (hash(floor(position)) - 0.5) / 255.0;
    return half4(half3(clamp(color, 0.0, 1.0)), 1.0);
}
"""
