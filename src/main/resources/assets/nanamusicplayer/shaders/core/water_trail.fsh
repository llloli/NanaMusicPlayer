#version 150

// 拖尾的左右边界是两条关于纵向参数 u 的二次曲线；二者之间形成随轨迹变化的透明水带。
// 颜色、暗部和反光同样采样当前画面，使用与水滴相同的折射、菲涅耳和多光源高光思路。
uniform vec3 TrailLeft;   // a + b*u + c*u^2
uniform vec3 TrailRight;  // a + b*u + c*u^2
uniform vec2 TrailAlpha;  // 旧尾端 alpha、新头端 alpha
uniform vec4 ColorModulator;
uniform sampler2D Sampler0;
uniform float ClipEnabled;
uniform vec2 ClipCenter;
uniform vec2 ClipHalfSize;
uniform vec4 ClipRadii;

in vec2 localPos;
in vec2 clipPos;
in vec4 vertexColor;

out vec4 fragColor;

float roundedBoxSdf(vec2 p, vec2 b, vec4 r) {
    r.xy = (p.x > 0.0) ? r.xy : r.zw;
    r.x = (p.y > 0.0) ? r.x : r.y;
    vec2 q = abs(p) - b + r.x;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r.x;
}

vec3 frameSample(vec2 uv) {
    return texture(Sampler0, clamp(uv, vec2(0.0), vec2(1.0))).rgb;
}

void main() {
    float u = clamp(localPos.y * 0.5 + 0.5, 0.0, 1.0);
    float left = TrailLeft.x + (TrailLeft.y + TrailLeft.z * u) * u;
    float right = TrailRight.x + (TrailRight.y + TrailRight.z * u) * u;
    if (right < left) {
        float swap = left;
        left = right;
        right = swap;
    }

    vec2 p = localPos;
    // 正值在带外，负值在带内；AA 用该隐式函数的屏幕导数。
    float field = max(left - p.x, p.x - right);
    float aa = max(fwidth(field), 1e-4);
    float inside = clamp(0.5 - field / aa, 0.0, 1.0);
    if (inside <= 0.002) {
        discard;
    }

    float halfWidth = max((right - left) * 0.5, 0.08);
    float thickness = clamp(-field / halfWidth, 0.0, 1.0);
    vec2 normal = normalize(vec2(dFdx(field), dFdy(field)) + vec2(1e-6));
    float fresnel = pow(1.0 - thickness, 2.2);

    vec2 frameSize = vec2(textureSize(Sampler0, 0));
    vec2 screenUv = gl_FragCoord.xy / frameSize;
    vec2 bodyPixels = 1.0 / max(fwidth(p), vec2(1e-5));
    float trailPixels = min(bodyPixels.x, bodyPixels.y);
    vec2 shift = normal * (trailPixels * (0.035 + 0.12 * thickness)) / frameSize;

    vec3 refracted;
    refracted.r = frameSample(screenUv + shift * 1.18).r;
    refracted.g = frameSample(screenUv + shift).g;
    refracted.b = frameSample(screenUv + shift * 0.84).b;
    vec3 reflected = min(frameSample(screenUv - shift * 1.45).rgb * 1.10 + 0.015, vec3(1.0));

    vec2 lightKey = normalize(vec2(-0.60, -0.80));
    vec2 lightBack = normalize(vec2(0.60, 0.80));
    vec2 lightSideA = normalize(vec2(0.60, -0.80));
    vec2 lightSideB = normalize(vec2(-0.60, 0.80));
    float glints = clamp(
            pow(max(dot(normal, lightKey), 0.0), 3.2) * 1.10
                    + pow(max(dot(normal, lightBack), 0.0), 3.2) * 0.72
                    + pow(max(dot(normal, lightSideA), 0.0), 6.0) * 0.46
                    + pow(max(dot(normal, lightSideB), 0.0), 6.0) * 0.30,
            0.0, 1.0);
    float broadSpec = pow(max(dot(normal, lightKey), 0.0), 2.2);

    vec3 color = mix(refracted, reflected, 0.28 * fresnel);
    color = mix(color, vec3(0.80, 0.93, 1.0), 0.045);
    color = mix(color, vec3(1.0),
            clamp(glints * 0.82 + broadSpec * 0.25 + fresnel * 0.15, 0.0, 1.0));

    float trailAlpha = mix(TrailAlpha.x, TrailAlpha.y, u);
    float alpha = inside * trailAlpha
            * clamp(0.16 + 0.34 * fresnel + 0.42 * glints + 0.14 * broadSpec, 0.0, 1.0);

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
