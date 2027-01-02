#version 150

uniform sampler2D Sampler0; // 光学合成结果
uniform sampler2D Sampler1; // 镜头水滴高度场
uniform sampler2D Sampler2; // 玻璃水滴高度场
uniform sampler2D Sampler3; // 静态装饰水珠高度场
uniform vec4 ColorModulator;
uniform float Aspect;
uniform float Film;
uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

in vec2 clipPos;
in vec4 vertexColor;

out vec4 fragColor;

const float NORMAL_SCALE = 1.15;

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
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

void main() {
    vec2 frameSize = vec2(textureSize(Sampler0, 0));
    vec2 uv = gl_FragCoord.xy / max(frameSize, vec2(1.0));

    vec3 color = texture(Sampler0, uv).rgb;
    vec4 lensField = textureLod(Sampler1, uv, 0.0);
    vec4 glassField = texture(Sampler2, uv);
    vec3 lensNormal = fieldNormal(Sampler1, uv);
    vec3 glassNormal = fieldNormal(Sampler2, uv);

    float glassMask = clamp(glassField.g, 0.0, 1.0);
    float wetMask = clamp(glassField.a, 0.0, 1.0);
    float lensRadius = lensField.b;

    // 小镜头水滴在高度场 mip 上柔和轮廓；大透镜从 mip0 采样，边缘保持清晰。
    float lensBlur = 1.0 - smoothstep(0.0025, 0.012, lensRadius);
    float lensSharp = 1.0 - lensBlur;
    float lensMask = clamp(textureLod(Sampler1, uv, lensBlur * 1.4).g, 0.0, 1.0);

    vec3 keyLight = normalize(vec3(-0.55, 0.76, 0.30));
    vec3 backLight = normalize(vec3(0.55, -0.30, 0.40));

    float lensSpec = pow(max(dot(lensNormal, keyLight), 0.0),
            mix(24.0, 12.0, lensBlur)) * mix(0.55, 1.35, lensSharp);
    lensSpec += pow(max(dot(lensNormal, backLight), 0.0),
            mix(30.0, 18.0, lensBlur)) * 0.36;
    lensSpec *= lensMask;

    float glassSpec = pow(max(dot(glassNormal, keyLight), 0.0), 20.0) * 0.95;
    glassSpec += pow(max(dot(glassNormal, backLight), 0.0), 28.0) * 0.35;
    glassSpec *= glassMask;

    float wetSpec = pow(max(dot(glassNormal, keyLight), 0.0), 24.0)
            * wetMask * 0.55;

    // 装饰珠非常小且扁，额外给一点独立高光，否则在明亮界面上几乎不可见。
    float staticSpec = 0.0;
    float staticMask = clamp(textureLod(Sampler3, uv, 0.0).g, 0.0, 1.0);
    if (staticMask > 0.01) {
        vec3 staticNormal = fieldNormal(Sampler3, uv);
        staticSpec = pow(max(dot(staticNormal, keyLight), 0.0), 30.0) * 0.9
                + pow(max(dot(staticNormal, backLight), 0.0), 38.0) * 0.28;
        staticSpec *= staticMask * 0.55;
    }

    vec3 specular = vec3(0.84, 0.93, 1.0)
            * (lensSpec + glassSpec + wetSpec + staticSpec) * Film;
    color = clamp(color + specular, vec3(0.0), vec3(1.0));

    float alpha = 1.0;
    if (ClipEnabled > 0.5) {
        float clipD = roundedBoxSdf(clipPos - ClipCenter, ClipHalfSize, ClipRadii);
        float clipAA = max(fwidth(clipD), 1e-4);
        alpha *= clamp(0.5 - clipD / clipAA, 0.0, 1.0);
    }
    if (alpha <= 0.002) {
        discard;
    }

    vec4 result = vec4(color, alpha) * vertexColor * ColorModulator;
    if (result.a <= 0.002) {
        discard;
    }
    fragColor = result;
}
