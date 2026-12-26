#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec2 localPos;
out vec2 clipPos;
out vec4 vertexColor;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // UV0 是水珠包围盒内的 0..1 坐标；转成以水珠中心为原点的局部坐标。
    localPos = UV0 * 2.0 - 1.0;
    clipPos = Position.xy;
    vertexColor = Color;
}
