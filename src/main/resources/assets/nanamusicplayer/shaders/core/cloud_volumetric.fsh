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

const int PRIMARY_STEPS = 20;
const int LIGHT_STEPS = 4;
const float PI = 3.14159265359;
// 云层高度范围：摄像机位于 y=0，所有射线向上穿过该云层，看到云底和侧壁。
const float CLOUD_BASE = 0.95;
const float CLOUD_TOP = 1.95;

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

// 局部风场：位置和时间同时影响采样坐标，云体不只是整体平移的一块噪声。
vec3 windSway(vec3 p) {
    float t = CloudTime;
    vec3 sway = vec3(
            sin(p.y * 1.70 + t * 0.050),
            sin(p.z * 1.40 - t * 0.041),
            sin(p.x * 1.90 + t * 0.045));
    return sway * (0.045 + Wind * 0.085);
}

// Henyey-Greenstein 前向散射相位函数。
float hgPhase(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (4.0 * PI * pow(1.0 + g2 - 2.0 * g * cosTheta, 1.5));
}

// 3D 密度场。R=fBM 大形，G=Worley 云泡，B=高频细节，A=额外 3D Worley 空洞；
// 低/中频、高频细节分别使用不同尺度和不同风速。详细模式用于主光线，
// 光照方向上的自阴影只使用较便宜的 base 版本。
float cloudDensity(vec3 p, float overcast, vec3 baseDrift, vec3 detailDrift, bool detailed) {
    vec3 sway = windSway(p);
    float clearDay = (1.0 - clamp(Night, 0.0, 1.0)) * (1.0 - overcast);
    // 各向同性采样三维噪声，避免上一版压垂直频率造成的纵向拉伸。
    vec3 basePos = p * 0.60 + baseDrift + sway + CloudOffset;
    vec4 base = texture(Sampler0, basePos);
    float baseShape = base.r * 0.52 + base.g * 0.42 + base.b * 0.06;
    // 降低高频 Worley 空洞的权重；只在晴天白天额外减少一点侵蚀。
    baseShape -= smoothstep(0.58, 0.86, base.a) * mix(0.08 - 0.04 * clearDay, 0.04, overcast);

    float shape = baseShape;
    float composition = 0.5;
    float detailEdge = 0.5;
    if (detailed) {
        vec3 detailPos = p * 1.20 + detailDrift - sway * 1.25 + CloudOffset * 1.7;
        vec4 detail = texture(Sampler0, detailPos);
        // 内部尽量平滑，高频噪声主要通过阈值在云边留下清晰而不规则的轮廓。
        shape = baseShape * 0.97 + detail.b * 0.03;
        shape -= (detail.b - 0.5) * mix(0.04, 0.02, overcast);
        composition = detail.r;
        detailEdge = detail.b;
    }

    float threshold = mix(0.585, 0.545, overcast)
            + (composition - 0.5) * mix(0.03, 0.02, overcast)
            + (detailEdge - 0.5) * mix(0.08, 0.03, overcast);
    // 很慢的空间波动让云团逐渐膨胀、消散，而不是只做刚体平移。
    float breathe = sin(p.x * 1.10 + CloudTime * 0.018)
            * cos(p.y * 1.40 - CloudTime * 0.015 + p.z * 0.70);
    threshold += breathe * mix(0.025, 0.012, overcast);

    float softness = mix(0.050, 0.080, overcast);
    // 云层只存在于水平高度区间内；光路采样超出该区间时密度为零，
    // 避免云顶之外的噪声错误地给云底投影。
    float heightMask = smoothstep(CLOUD_BASE, CLOUD_BASE + 0.16, p.y)
            * (1.0 - smoothstep(CLOUD_TOP - 0.16, CLOUD_TOP, p.y));
    return pow(smoothstep(threshold, threshold + softness, shape), 1.25) * heightMask;
}

void main() {
    float weightSum = ClearWeight + OvercastWeight;
    if (weightSum <= 0.001) {
        discard;
    }
    float total = clamp(weightSum, 0.0, 1.0);
    float overcast = clamp(OvercastWeight / max(weightSum, 0.0001), 0.0, 1.0);

    vec3 rainLit = vec3(0.82, 0.86, 0.93);
    vec3 rainShade = vec3(0.42, 0.49, 0.60);
    vec3 snowLit = vec3(1.0, 1.0, 1.0);
    vec3 snowShade = vec3(0.86, 0.89, 0.95);
    vec3 overcastLit = mix(rainLit, snowLit, clamp(SnowMix, 0.0, 1.0));
    vec3 overcastShade = mix(rainShade, snowShade, clamp(SnowMix, 0.0, 1.0));

    float night = clamp(Night, 0.0, 1.0);
    vec3 clearLit = mix(vec3(1.0, 1.0, 1.0), vec3(0.72, 0.76, 0.85), night);
    vec3 clearShade = mix(vec3(0.82, 0.86, 0.92), vec3(0.50, 0.54, 0.64), night);
    vec3 litColor = mix(clearLit, overcastLit, overcast);
    vec3 shadeColor = mix(clearShade, overcastShade, overcast);

    // 整体风场：基础云团和细节云团使用不同速度。
    vec3 windDir = normalize(vec3(0.82, 0.06, 0.30));
    float windGain = 0.35 + Wind * 0.65;
    vec3 baseDrift = windDir * (CloudTime * 0.010 * windGain)
            + vec3(0.0, 0.0, CloudTime * 0.003);
    vec3 detailDrift = windDir * (CloudTime * 0.026 * windGain)
            + vec3(0.0, 0.0, CloudTime * 0.010);

    // 仰视云层的虚拟摄像机：y 轴向上，所有像素射线都朝上并略带透视，
    // 从云底下方穿过 CLOUD_BASE..CLOUD_TOP 的水平云层。
    vec2 ndc = vec2(cloudUv.x * 2.0 - 1.0, 1.0 - cloudUv.y * 2.0);
    vec3 rayOrigin = vec3(0.0);
    vec3 rayDir = normalize(vec3(
            ndc.x * CloudAspect * 0.40,
            0.75 + ndc.y * 0.32,
            1.0));
    if (rayDir.y <= 0.001) {
        discard;
    }
    float tEnter = CLOUD_BASE / rayDir.y;
    float tExit = CLOUD_TOP / rayDir.y;

    // 太阳从右上方照来；光线朝太阳方向前进时做自阴影采样。
    vec3 sunDir = normalize(vec3(0.48, 0.72, 0.50));
    float cosTheta = dot(rayDir, sunDir);
    float forward = hgPhase(max(cosTheta, -0.7), 0.58) * 2.6;
    float sunAmount = mix(1.0, 0.55, overcast) * mix(0.55, 1.0, 1.0 - night);
    float clearDay = (1.0 - night) * (1.0 - overcast);
    float absorption = mix(2.3 + 0.4 * clearDay, 1.9, overcast);
    float ambientStrength = mix(0.66, 0.92, max(overcast, night));
    const float lightStepSize = 0.16;

    float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float stepSize = (tExit - tEnter) / float(PRIMARY_STEPS);
    float transmittance = 1.0;
    vec3 accum = vec3(0.0);

    for (int i = 0; i < PRIMARY_STEPS; i++) {
        float t = mix(tEnter, tExit, (float(i) + jitter) / float(PRIMARY_STEPS));
        vec3 samplePos = rayOrigin + rayDir * t;
        float density = cloudDensity(samplePos, overcast, baseDrift, detailDrift, true);
        if (density <= 0.001) {
            continue;
        }

        float sunTransmittance = 1.0;
        vec3 lightPos = samplePos;
        for (int j = 0; j < LIGHT_STEPS; j++) {
            lightPos += sunDir * lightStepSize;
            float lightDensity = cloudDensity(lightPos, overcast, baseDrift, detailDrift, false);
            sunTransmittance *= exp(-lightDensity * lightStepSize * 2.8);
        }

        float edge = 1.0 - smoothstep(0.0, 0.40, density);
        float silver = pow(max(cosTheta, 0.0), 5.0) * sunTransmittance * edge;
        vec3 sampleColor = shadeColor * ambientStrength
                + litColor * sunAmount * (sunTransmittance * (0.30 + forward))
                + litColor * sunAmount * silver * 0.75;

        float alpha = 1.0 - exp(-density * stepSize * absorption);
        accum += transmittance * alpha * sampleColor;
        transmittance *= 1.0 - alpha;
        if (transmittance < 0.02) {
            break;
        }
    }

    float coverage = 1.0 - transmittance;
    if (coverage <= 0.002) {
        discard;
    }
    vec3 color = clamp(accum / coverage, 0.0, 1.0);
    float alpha = coverage * total;
    // 落雷时云层被冷白色闪光照亮。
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
