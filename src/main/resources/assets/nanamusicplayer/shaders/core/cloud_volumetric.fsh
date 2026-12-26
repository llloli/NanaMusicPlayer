#version 150

uniform sampler3D Sampler0;
uniform vec4 ColorModulator;
uniform float CloudTime;
uniform float ClearWeight;
uniform float OvercastWeight;
uniform float SnowMix;
uniform float LightningFlash;
uniform float CloudAspect;
uniform float Wind;
uniform vec3 CloudOffset;

uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

in vec2 cloudUv;
in vec2 clipPos;
in vec4 vertexColor;

out vec4 fragColor;

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

// 三维噪声纹理的 R/G/B 分别是云团大形、Worley 云泡、边缘细节。
float noiseAt(vec3 p) {
    vec4 n = texture(Sampler0, p);
    return n.r * 0.46 + n.g * 0.39 + n.b * 0.15;
}

void main() {
    float weightSum = ClearWeight + OvercastWeight;
    if (weightSum <= 0.001) {
        discard;
    }
    float total = clamp(weightSum, 0.0, 1.0);
    float overcast = clamp(OvercastWeight / max(weightSum, 0.0001), 0.0, 1.0);

    float threshold = mix(0.60, 0.57, overcast);
    float softness = mix(0.08, 0.09, overcast);
    float absorption = mix(3.0, 2.6, overcast);

    vec3 drift = vec3(
            CloudTime * (0.006 + Wind * 0.014),
            CloudTime * 0.0015,
            CloudTime * 0.0025);
    vec3 basePos = vec3(cloudUv.x * CloudAspect, cloudUv.y, 0.0) * 0.75 + drift + CloudOffset;
    vec3 lightStep = normalize(vec3(-0.55, -0.75, 0.35)) * 0.11;

    vec3 rainLit = vec3(0.82, 0.86, 0.93);
    vec3 rainShade = vec3(0.42, 0.49, 0.60);
    vec3 snowLit = vec3(1.0, 1.0, 1.0);
    vec3 snowShade = vec3(0.86, 0.89, 0.95);
    vec3 overcastLit = mix(rainLit, snowLit, clamp(SnowMix, 0.0, 1.0));
    vec3 overcastShade = mix(rainShade, snowShade, clamp(SnowMix, 0.0, 1.0));
    vec3 litColor = mix(vec3(1.0, 1.0, 1.0), overcastLit, overcast);
    // 晴天云固定为纯白，不再因体积受光采样而发灰。
    vec3 shadeColor = mix(vec3(1.0, 1.0, 1.0), overcastShade, overcast);

    const int STEPS = 8;
    float stepSize = 1.0 / float(STEPS);
    vec3 accum = vec3(0.0);
    float transmittance = 1.0;

    for (int i = 0; i < STEPS; i++) {
        float z = (float(i) + 0.5) * stepSize;
        vec3 samplePos = basePos + vec3(0.0, 0.0, z * 0.80);
        float n = noiseAt(samplePos);
        float density = pow(smoothstep(threshold, threshold + softness, n), 1.5);
        if (density > 0.001) {
            float lightNoise = noiseAt(samplePos + lightStep);
            float light = exp(-max(lightNoise - threshold * 0.62, 0.0) * 3.8);
            float alpha = 1.0 - exp(-density * stepSize * absorption);
            accum += transmittance * alpha * mix(shadeColor, litColor, light);
            transmittance *= 1.0 - alpha;
            if (transmittance < 0.02) {
                break;
            }
        }
    }

    float coverage = 1.0 - transmittance;
    if (coverage <= 0.002) {
        discard;
    }
    vec3 color = accum / coverage;
    float alpha = coverage * total;
    // 落雷时云层被冷白色闪光照亮，闪光结束后恢复原色。
    color = mix(color, vec3(0.95, 0.97, 1.0), clamp(LightningFlash, 0.0, 1.0) * 0.65);

    if (ClipEnabled > 0.5) {
        float clipD = roundedBoxSdf(clipPos - ClipCenter, ClipHalfSize, ClipRadii);
        float clipAA = max(fwidth(clipD), 1e-4);
        alpha *= clamp(0.5 - clipD / clipAA, 0.0, 1.0);
    }

    vec4 result = vec4(color, alpha) * vertexColor * ColorModulator;
    if (result.a <= 0.002) {
        discard;
    }
    fragColor = result;
}
