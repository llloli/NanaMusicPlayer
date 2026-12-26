#version 150

uniform sampler2D Sampler0;
uniform float UnitRange;
uniform float RasterMode;
uniform float GlowStrength;
uniform float GlowWidth;
uniform vec4 GlowColor;
uniform float GradientEnabled;
uniform vec3 GradientStart;
uniform vec3 GradientMid;
uniform vec3 GradientEnd;
uniform float GradientBoundary;
uniform float GradientBand;
uniform float GradientBand2;

in vec2 texCoord0;
in vec4 vertexColor;
in float lineX;

out vec4 fragColor;

float median(float r, float g, float b) {
    return max(min(r, g), min(max(r, g), b));
}

float rasterMask(vec2 uv) {
    vec4 value = texture(Sampler0, uv);
    return RasterMode > 2.5 ? value.a : (RasterMode > 1.5 ? value.r : value.a);
}

float rasterEdge(vec2 uv, vec2 stepUv) {
    float edge = 0.0;
    edge += 1.0 - rasterMask(uv + vec2(stepUv.x, 0.0));
    edge += 1.0 - rasterMask(uv + vec2(-stepUv.x, 0.0));
    edge += 1.0 - rasterMask(uv + vec2(0.0, stepUv.y));
    edge += 1.0 - rasterMask(uv + vec2(0.0, -stepUv.y));
    edge += 1.0 - rasterMask(uv + vec2(stepUv.x, stepUv.y) * 0.7071);
    edge += 1.0 - rasterMask(uv + vec2(-stepUv.x, stepUv.y) * 0.7071);
    edge += 1.0 - rasterMask(uv + vec2(stepUv.x, -stepUv.y) * 0.7071);
    edge += 1.0 - rasterMask(uv + vec2(-stepUv.x, -stepUv.y) * 0.7071);
    return clamp(edge / 8.0, 0.0, 1.0);
}

void main() {
    vec4 texel = texture(Sampler0, texCoord0);

    vec3 base = vertexColor.rgb;
    if (GradientEnabled > 0.5) {
        float width1 = max(0.001, GradientBand);
        float width2 = max(0.001, GradientBand2);
        float t1 = smoothstep(GradientBoundary - width1,
                GradientBoundary, lineX);
        float t2 = smoothstep(GradientBoundary,
                GradientBoundary + width2, lineX);
        base = mix(mix(GradientStart, GradientMid, t1), GradientEnd, t2);
    }

    // 彩色字体图集：默认字体 / 中文字形的 RGB 是白色、字形由 alpha 提供，
    // 因此白色像素走统一的填充、渐变和内发光；真正有颜色的字形（emoji 等）保留纹理颜色。
    if (RasterMode > 2.5) {
        vec3 maskRgb = base;
        if (GlowStrength > 0.001) {
            vec2 stepUv = fwidth(texCoord0) * max(GlowWidth, 0.001);
            float inner = rasterEdge(texCoord0, stepUv) * GlowStrength;
            maskRgb = clamp(base + GlowColor.rgb * inner, 0.0, 1.0);
        }
        float white = step(0.98, min(texel.r, min(texel.g, texel.b)));
        vec3 colored = texel.rgb * vertexColor.rgb;
        fragColor = vec4(mix(colored, maskRgb, white), vertexColor.a * texel.a);
        return;
    }

    // 单通道光栅回退：没有 SDF 数据，用周围透明度估算内发光，再绘制填充与渐变。
    if (RasterMode > 0.5) {
        vec3 rgb = base;
        if (RasterMode > 1.5 && GlowStrength > 0.001) {
            vec2 stepUv = fwidth(texCoord0) * max(GlowWidth, 0.001);
            float inner = rasterEdge(texCoord0, stepUv) * GlowStrength;
            rgb = clamp(base + GlowColor.rgb * inner, 0.0, 1.0);
        }
        float alpha = RasterMode > 1.5 ? texel.r : texel.a;
        fragColor = vec4(rgb, vertexColor.a * alpha);
        return;
    }

    // 将 MSDF 距离换算为屏幕像素。图集尺寸为 4096x4096，直接使用
    // 1/fwidth 会受图集尺寸影响，导致描边/发光变成亚像素效果。
    vec2 atlasSize = vec2(textureSize(Sampler0, 0));
    float texelsPerPixel = max(1e-4, 0.5 * dot(fwidth(texCoord0), atlasSize));
    float screenPxRange = max(2.0 * UnitRange / texelsPerPixel, 1.0);
    float dPx = screenPxRange * (median(texel.r, texel.g, texel.b) - 0.5);

    // Caxton 的 msdf() 使用线性 1px 覆盖斜坡；smoothstep 可柔化尖锐连接。
    float fill = clamp(dPx + 0.5, 0.0, 1.0);
    float inner = dPx > 0.0
            ? exp(-dPx / max(GlowWidth, 0.001)) * GlowStrength
            : 0.0;

    vec3 rgb = clamp(base + GlowColor.rgb * inner, 0.0, 1.0);
    float alpha = fill;

    fragColor = vec4(rgb, alpha * vertexColor.a);
}
