#version 150

uniform sampler2D Sampler0; // 抓取的主画面
uniform sampler2D Sampler1; // 玻璃水滴高度场与湿润场
uniform sampler2D Sampler2; // 高分辨率静态装饰水珠高度场
uniform float Aspect;
uniform float Film;

out vec4 fragColor;

const float F0 = 0.0204;
const float NORMAL_SCALE = 1.15;
const float GLASS_REFRACTION = 0.018;
const float GLASS_REFLECTION = 1.75;

float fresnel(float normalZ) {
    float cosTheta = clamp(normalZ, 0.0, 1.0);
    return F0 + (1.0 - F0) * pow(1.0 - cosTheta, 5.0);
}

vec3 fieldNormal(sampler2D field, vec2 uv) {
    vec2 texel = 1.0 / max(vec2(textureSize(field, 0)), vec2(1.0));
    float hR = textureLod(field, uv + vec2(texel.x, 0.0), 0.0).r;
    float hL = textureLod(field, uv - vec2(texel.x, 0.0), 0.0).r;
    float hU = textureLod(field, uv + vec2(0.0, texel.y), 0.0).r;
    float hD = textureLod(field, uv - vec2(0.0, texel.y), 0.0).r;
    float dx = (hR - hL) / (2.0 * texel.x * Aspect);
    float dyDown = (hD - hU) / (2.0 * texel.y);
    return normalize(vec3(-dx * NORMAL_SCALE, dyDown * NORMAL_SCALE, 1.0));
}

vec3 refractionSample(vec2 uv, vec2 shift, float lod, float dispersion) {
    vec3 color;
    color.r = textureLod(Sampler0,
            clamp(uv + shift * (1.0 + dispersion), vec2(0.0), vec2(1.0)), lod).r;
    color.g = textureLod(Sampler0,
            clamp(uv + shift, vec2(0.0), vec2(1.0)), lod).g;
    color.b = textureLod(Sampler0,
            clamp(uv + shift * (1.0 - dispersion), vec2(0.0), vec2(1.0)), lod).b;
    return color;
}

void main() {
    vec2 frameSize = vec2(textureSize(Sampler0, 0));
    vec2 uv = gl_FragCoord.xy / max(frameSize, vec2(1.0));

    vec4 glassField = texture(Sampler1, uv);
    vec3 glassNormal = fieldNormal(Sampler1, uv);
    float glassMask = clamp(glassField.g, 0.0, 1.0);
    float wetMask = clamp(glassField.a, 0.0, 1.0);

    vec2 glassShift = vec2(glassNormal.x / Aspect, glassNormal.y)
            * GLASS_REFRACTION;
    vec3 glassRefracted = refractionSample(uv, glassShift, 0.0, 0.08);
    vec3 glassReflected = textureLod(Sampler0,
            clamp(uv - glassShift * GLASS_REFLECTION, vec2(0.0), vec2(1.0)), 1.4).rgb;
    float glassFresnel = fresnel(glassNormal.z);
    vec3 glassColor = mix(glassRefracted, glassReflected, glassFresnel);
    float glassSurface = clamp(glassMask + wetMask * (1.0 - glassMask) * 0.85,
            0.0, 1.0);

    vec3 color = textureLod(Sampler0, uv, 0.0).rgb;
    color = mix(color, glassColor, glassSurface * Film);

    // 静态装饰珠使用独立的高分辨率高度场，避免在玻璃动态场的低分辨率里被缩成亚像素而消失。
    vec4 staticField = texture(Sampler2, uv);
    float staticMask = clamp(staticField.g, 0.0, 1.0);
    if (staticMask > 0.002) {
        vec3 staticNormal = fieldNormal(Sampler2, uv);
        vec2 staticShift = vec2(staticNormal.x / Aspect, staticNormal.y)
                * GLASS_REFRACTION * 0.85;
        vec3 staticRefracted = refractionSample(uv, staticShift, 0.0, 0.08);
        vec3 staticReflected = textureLod(Sampler0,
                clamp(uv - staticShift * GLASS_REFLECTION, vec2(0.0), vec2(1.0)), 1.4).rgb;
        vec3 staticColor = mix(staticRefracted, staticReflected, fresnel(staticNormal.z));
        color = mix(color, staticColor, staticMask * Film);
    }
    fragColor = vec4(clamp(color, vec3(0.0), vec3(1.0)), 1.0);
}
