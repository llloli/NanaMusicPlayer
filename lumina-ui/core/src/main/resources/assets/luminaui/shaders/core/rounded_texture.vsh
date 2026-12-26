#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec2 HalfSize;
uniform vec4 TexRect;

out vec2 localPos;
out vec2 clipPos;
out vec2 texUv;
out vec4 vertexColor;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // UV0 是画布坐标下相对圆角矩形中心的局部坐标（由 CPU 直接传入，不受 PoseStack 影响）。
    localPos = UV0;
    clipPos = Position.xy;
    vec2 t = (UV0 + HalfSize) / max(HalfSize * 2.0, vec2(1e-4));
    texUv = mix(TexRect.xy, TexRect.zw, t);
    vertexColor = Color;
}
