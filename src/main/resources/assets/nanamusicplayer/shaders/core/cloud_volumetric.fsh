#version 150

uniform sampler3D Sampler0;
uniform vec4 ColorModulator;
uniform float CloudTime;
uniform float ClearWeight;
uniform float OvercastWeight;
uniform float SnowMix;
uniform float LightningFlash;
uniform float Night;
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
// 这里提高细节权重，并让高频细节反向侵蚀轮廓，避免云团边缘像均匀的白色烟雾。
float cloudField(vec3 p, float overcast) {
    vec3 n = texture(Sampler0, p).rgb;
    float shape = n.r * 0.44 + n.g * 0.38 + n.b * 0.18;
    shape -= (n.b - 0.5) * mix(0.12, 0.05, overcast);
    return shape;
}

void main() {
    float weightSum = ClearWeight + OvercastWeight;
    if (weightSum <= 0.001) {
        discard;
    }
    float total = clamp(weightSum, 0.0, 1.0);
    float overcast = clamp(OvercastWeight / max(weightSum, 0.0001), 0.0, 1.0);

    // 晴天云边缘再收紧一些，并增加一点吸收，让云团更像有体积的积云；
    // 阴云保持原来的覆盖阈值和柔和边缘。
    float threshold = mix(0.615, 0.57, overcast);
    float softness = mix(0.060, 0.09, overcast);
    float absorption = mix(3.1, 2.6, overcast);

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
    // 晴天云白天再提白：受光面纯白，背光面只留很浅的蓝灰阴影；
    // 夜晚保留偏蓝的月光云，但整体明显提亮，不再压成一整块黑团；
    // 阴云/雨雪云的配色保持原样。
    float night = clamp(Night, 0.0, 1.0);
    vec3 clearLit = mix(vec3(1.0, 1.0, 1.0), vec3(0.72, 0.76, 0.85), night);
    vec3 clearShade = mix(vec3(0.82, 0.86, 0.92), vec3(0.50, 0.54, 0.64), night);
    vec3 litColor = mix(clearLit, overcastLit, overcast);
    vec3 shadeColor = mix(clearShade, overcastShade, overcast);

    const int STEPS = 12;
    float stepSize = 1.0 / float(STEPS);
    vec3 accum = vec3(0.0);
    float transmittance = 1.0;

    for (int i = 0; i < STEPS; i++) {
        float z = (float(i) + 0.5) * stepSize;
        vec3 samplePos = basePos + vec3(0.0, 0.0, z * 0.80);
        float n = cloudField(samplePos, overcast);
        float density = pow(smoothstep(threshold, threshold + softness, n), 1.5);
        if (density > 0.001) {
            float lightNoise = cloudField(samplePos + lightStep, overcast);
            float light = exp(-max(lightNoise - threshold * mix(0.55, 0.62, overcast), 0.0)
                    * mix(4.8, 3.8, overcast));
            float edge = 1.0 - smoothstep(threshold, threshold + softness, n);
            vec3 sampleColor = mix(shadeColor, litColor, clamp(light, 0.0, 1.0));
            // 受光的薄边缘补一点银色亮边，模拟光穿过云边时的散射。
            sampleColor += litColor * (edge * light * 0.10);
            float alpha = 1.0 - exp(-density * stepSize * absorption);
            accum += transmittance * alpha * sampleColor;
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
