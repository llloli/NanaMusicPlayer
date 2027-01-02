#version 150

uniform sampler2D Sampler0; // 已包含玻璃层的光学结果
uniform sampler2D Sampler1; // 镜头水滴高度场
uniform float Aspect;
uniform float Film;

out vec4 fragColor;

const float F0 = 0.0204;
const float NORMAL_SCALE = 1.15;
const float LENS_REFRACTION = 0.026;
const float LENS_REFLECTION = 1.85;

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

    // 镜头半径决定景深：小水珠取更高层级采样，大透镜保持清晰。
    float lensRadius = textureLod(Sampler1, uv, 0.0).b;
    float lensBlur = 1.0 - smoothstep(0.0025, 0.012, lensRadius);
    float lensLod = lensBlur * 2.7;
    float lensMask = textureLod(Sampler1, uv, lensBlur * 1.4).g;
    vec3 lensNormal = fieldNormal(Sampler1, uv);
    lensMask = clamp(lensMask, 0.0, 1.0);

    vec2 lensShift = vec2(lensNormal.x / Aspect, lensNormal.y)
            * LENS_REFRACTION;
    vec3 lensRefracted = refractionSample(uv, lensShift, lensLod, 0.11);
    vec3 lensReflected = textureLod(Sampler0,
            clamp(uv - lensShift * LENS_REFLECTION, vec2(0.0), vec2(1.0)),
            max(0.6, lensLod)).rgb;
    float lensFresnel = fresnel(lensNormal.z);
    vec3 lensColor = mix(lensRefracted, lensReflected, lensFresnel);

    vec3 color = textureLod(Sampler0, uv, 0.0).rgb;
    color = mix(color, lensColor, lensMask * Film);
    fragColor = vec4(clamp(color, vec3(0.0), vec3(1.0)), 1.0);
}
