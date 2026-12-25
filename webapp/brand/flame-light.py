"""Renders `webapp/src/components/brand/flame/light.webp`, the light on the body of Hephaestus.

    blender --background --factory-startup --python-exit-code 1 --python webapp/brand/flame-light.py [-- other.webp]

The shader of the living flame reads its color from this picture: from left to right the direction in
which the surface looks, from bottom to top the height. The body comes from `form.ts`, which owns it.
"""

import re
import sys
import tempfile
from math import cos, pi, radians, sin
from pathlib import Path

import bpy
import numpy as np
from mathutils import Vector

FLAME = Path(__file__).resolve().parents[1] / "src/components/brand/flame"
WIDTH, HEIGHT = 256, 128
OVERSAMPLING = 4
SAMPLES = 128
TOP = 2.79
"""The tip of the body. `form.ts`, `movement.ts` and `shader.ts` have the same height."""
YAW = radians(15)
"""The camera looks at the body from this side. The middle column of the picture looks at the camera."""


TRIM = np.array(
    [
        (0.05, 1.19, 1.16, 1.31),
        (0.15, 1.15, 1.10, 0.72),
        (0.30, 1.13, 1.05, 0.55),
        (0.50, 1.09, 1.01, 0.71),
        (0.70, 1.04, 0.96, 0.83),
        (0.90, 1.01, 0.98, 0.89),
        (1.30, 0.93, 0.91, 0.80),
        (1.90, 0.92, 0.91, 0.87),
        (2.20, 0.96, 0.95, 0.96),
    ]
)
"""Height, then a factor for red, green and blue. It takes the rendered clay to the color of the approved figure."""


def color(code):
    channels = [int(code[i : i + 2], 16) / 255 for i in (0, 2, 4)]
    return [((c + 0.055) / 1.055) ** 2.4 for c in channels] + [1]


def rings():
    """Height, half width, half depth, center x and center y of the body, along a cubic B-spline."""
    source = (FLAME / "form.ts").read_text()
    table = re.search(r"const BODY: Ring\[\] = \[(.*?)\n\];", source, re.S).group(1)
    points = np.array([[float(n) for n in row.split(",")] for row in re.findall(r"\[([^\]]+)\]", table)])
    if points[-1][0] != TOP:
        raise SystemExit(f"The body ends at {points[-1][0]}, not at {TOP}. Change that height here, in form.ts, movement.ts and shader.ts.")
    last = len(points) - 1
    for t in np.linspace(0, last, 151):
        i = min(int(t), last)
        u = t - i
        near = [points[min(max(i + offset, 0), last)] for offset in (-1, 0, 1, 2)]
        weights = ((1 - u) ** 3, 3 * u**3 - 6 * u * u + 4, -3 * u**3 + 3 * u * u + 3 * u + 1, u**3)
        yield sum(point * weight for point, weight in zip(near, weights)) / 6


def rounded(value):
    """A section is a little fuller than an ellipse."""
    return np.sign(value) * np.abs(value) ** 0.93


def add_body(material):
    """A mesh whose texture is the picture: a column for each direction, a row for each height."""
    columns = 512
    look = (np.arange(columns + 1) / columns - 0.5) * 2 * pi + YAW
    vertices, places = [], []
    for height, width, depth, x, y in rings():
        height = min(max(height, 0), TOP)
        around = np.arctan2(-np.cos(look) * max(depth, 1e-4), np.sin(look) * max(width, 1e-4))
        px = width * rounded(np.cos(around)) + x
        lean = px * 0.098 * (0.5 - 0.5 * cos(pi * min(1, height / 1.94)))
        vertices.append(np.c_[px, depth * rounded(np.sin(around)) + y, height + lean])
        places.append(np.c_[np.arange(columns + 1) / columns, np.full(columns + 1, height / TOP)])
    stride = columns + 1
    faces = [
        (i * stride + j, i * stride + j + 1, (i + 1) * stride + j + 1, (i + 1) * stride + j)
        for i in range(len(vertices) - 1)
        for j in range(columns)
    ]
    data = bpy.data.meshes.new("Body")
    data.from_pydata(np.concatenate(vertices).tolist(), [], faces)
    data.shade_smooth()
    data.materials.append(material)
    corners = np.empty(len(data.loops), int)
    data.loops.foreach_get("vertex_index", corners)
    layer = data.uv_layers.new(name="Picture")
    layer.data.foreach_set("uv", np.concatenate(places)[corners].astype("f").ravel())
    body = bpy.data.objects.new("Body", data)
    bpy.context.collection.objects.link(body)
    return body


def add_material():
    """Fired clay: dark red at the foot, yellow at the tip, and the tip glows."""
    material = bpy.data.materials.new("Fired clay")
    material.use_nodes = True
    tree = material.node_tree
    surface = tree.nodes["Principled BSDF"]
    for name, value in {
        "Roughness": 0.328,
        "Metallic": 0.22,
        "Coat Weight": 0.06,
        "Coat Roughness": 0.15,
        "Subsurface Weight": 0.17,
        "Subsurface Scale": 0.13,
        "Emission Color": color("FFA010"),
    }.items():
        surface.inputs[name].default_value = value

    place = tree.nodes.new("ShaderNodeTexCoord")
    along = tree.nodes.new("ShaderNodeVectorMath")
    along.operation = "DOT_PRODUCT"
    along.inputs[1].default_value = (0.18, 0, 0.92)
    ramp = tree.nodes.new("ShaderNodeValToRGB")
    ramp.color_ramp.interpolation = "B_SPLINE"
    stops = [(0.01, "7A1E17"), (0.25, "DD3B13"), (0.51, "FF7018"), (0.81, "FFAC2B"), (0.98, "FFC24E")]
    for i, (position, code) in enumerate(stops):
        elements = ramp.color_ramp.elements
        stop = elements[i] if i < 2 else elements.new(position)
        stop.position = position
        stop.color = color(code)
    tree.links.new(place.outputs["Generated"], along.inputs[0])
    tree.links.new(along.outputs["Value"], ramp.inputs["Fac"])
    tree.links.new(ramp.outputs["Color"], surface.inputs["Base Color"])

    # A fine grain spreads the shine.
    grain = tree.nodes.new("ShaderNodeTexNoise")
    grain.inputs["Scale"].default_value = 158
    grain.inputs["Detail"].default_value = 4
    grain.inputs["Roughness"].default_value = 0.69
    bump = tree.nodes.new("ShaderNodeBump")
    bump.inputs["Distance"].default_value = 0.013
    bump.inputs["Strength"].default_value = 0.271
    tree.links.new(place.outputs["Object"], grain.inputs["Vector"])
    tree.links.new(grain.outputs["Fac"], bump.inputs["Height"])
    tree.links.new(bump.outputs["Normal"], surface.inputs["Normal"])

    split = tree.nodes.new("ShaderNodeSeparateXYZ")
    glow = tree.nodes.new("ShaderNodeMapRange")
    glow.interpolation_type = "SMOOTHSTEP"
    for name, value in {"From Min": 1.55, "From Max": 2.75, "To Min": 0, "To Max": 0.55}.items():
        glow.inputs[name].default_value = value
    tree.links.new(place.outputs["Object"], split.inputs[0])
    tree.links.new(split.outputs["Z"], glow.inputs["Value"])
    tree.links.new(glow.outputs["Result"], surface.inputs["Emission Strength"])
    return material


def add_studio(scene):
    """A pale floor, a pale sky and three soft lamps."""
    scene.world = bpy.data.worlds.new("Sky")
    scene.world.use_nodes = True
    sky = scene.world.node_tree.nodes["Background"]
    sky.inputs["Color"].default_value = color("F4F4FF")
    sky.inputs["Strength"].default_value = 0.39

    floor = bpy.data.materials.new("Floor")
    floor.use_nodes = True
    surface = floor.node_tree.nodes["Principled BSDF"]
    surface.inputs["Base Color"].default_value = color("DEDAD6")
    surface.inputs["Roughness"].default_value = 0.84
    surface.inputs["Emission Color"].default_value = color("DEDAD6")
    surface.inputs["Emission Strength"].default_value = 0.198
    bpy.ops.mesh.primitive_plane_add(size=900)
    bpy.context.object.data.materials.append(floor)

    for place, size, power, code in (
        ((-3.2, -4.5, 5.9), (2.879, 4.9), 517, "FFF6EC"),
        ((2, 3.5, 2.9), (0.817, 4.1), 272, "EDF1FF"),
        ((4.2, -1.7, 2.3), (1.470, 3.8), 85, "F5F9FF"),
    ):
        lamp = bpy.data.lights.new("Lamp", "AREA")
        lamp.shape = "RECTANGLE"
        lamp.size, lamp.size_y = size
        lamp.energy = power
        lamp.color = color(code)[:3]
        holder = bpy.data.objects.new("Lamp", lamp)
        bpy.context.collection.objects.link(holder)
        holder.location = place
        aim = Vector((0, 0, 1.1)) - holder.location
        holder.rotation_euler = aim.to_track_quat("-Z", "Y").to_euler()

    # The camera takes no picture. The shine of the clay depends on where it stands.
    camera = bpy.data.objects.new("Camera", bpy.data.cameras.new("Camera"))
    bpy.context.collection.objects.link(camera)
    pitch, distance, aim = radians(9.5), 3.7 * 120 / 36, Vector((0, 0, 1.5))
    camera.location = aim + distance * Vector((cos(pitch) * sin(YAW), -cos(pitch) * cos(YAW), sin(pitch)))
    camera.rotation_euler = (aim - camera.location).to_track_quat("-Z", "Y").to_euler()
    scene.camera = camera


def bake(scene, body):
    """The light that leaves the body, as sRGB values from 0 to 1, bottom row first."""
    size = (WIDTH * OVERSAMPLING, HEIGHT * OVERSAMPLING)
    scene.render.engine = "CYCLES"
    scene.cycles.samples = SAMPLES
    scene.cycles.use_denoising = False
    scene.cycles.max_bounces = 6
    scene.cycles.diffuse_bounces = 2
    scene.cycles.glossy_bounces = 3
    scene.view_settings.view_transform = "Khronos PBR Neutral"
    scene.view_settings.exposure = -0.36
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGB"
    scene.render.bake.view_from = "ACTIVE_CAMERA"
    scene.render.bake.use_pass_transmission = False
    scene.render.bake.margin = 6

    target = bpy.data.images.new("Light", *size, float_buffer=True)
    nodes = body.data.materials[0].node_tree.nodes
    texture = nodes.new("ShaderNodeTexImage")
    texture.image = target
    nodes.active = texture
    bpy.ops.object.select_all(action="DESELECT")
    body.select_set(True)
    bpy.context.view_layer.objects.active = body
    bpy.ops.object.bake(type="COMBINED")
    with tempfile.TemporaryDirectory() as directory:
        file = str(Path(directory) / "light.png")
        target.save_render(file, scene=scene)
        picture = bpy.data.images.load(file)
        pixels = np.empty(size[0] * size[1] * 4, "f")
        picture.pixels.foreach_get(pixels)
    return pixels.reshape(size[1], size[0], 4)[..., :3]


def soften(picture):
    """The final size, without the noise of the render. It wraps from right to left, not from top to bottom."""
    picture = picture.reshape(HEIGHT, OVERSAMPLING, WIDTH, OVERSAMPLING, 3).mean((1, 3))
    rows = np.arange(HEIGHT)
    clean = (rows + 0.5) / HEIGHT * TOP
    picture = picture[np.clip(rows, np.argmax(clean >= 0.03), np.argmin(clean <= 2.70) - 1)]
    offsets = range(-4, 5)
    weights = np.exp(-((np.array(offsets) / 2) ** 2))
    weights /= weights.sum()
    picture = sum(w * np.roll(picture, o, 1) for w, o in zip(weights, offsets))
    return sum(w * picture[np.clip(rows + o, 0, HEIGHT - 1)] for w, o in zip(weights, offsets))


def trim(picture):
    heights = (np.arange(HEIGHT) + 0.5) / HEIGHT * TOP
    factors = [np.interp(heights, TRIM[:, 0], TRIM[:, channel]) for channel in (1, 2, 3)]
    return np.clip(picture * np.stack(factors, axis=1)[:, None], 0, 1)


def main():
    arguments = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else []
    target = Path(arguments[0]).resolve() if arguments else FLAME / "light.webp"
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    add_studio(scene)
    body = add_body(add_material())
    light = trim(soften(bake(scene, body)))
    picture = bpy.data.images.new("Light", WIDTH, HEIGHT)
    picture.pixels.foreach_set(np.dstack([light, np.ones((HEIGHT, WIDTH))]).astype("f").ravel())
    picture.file_format = "WEBP"
    picture.save(filepath=str(target), quality=90)
    print(f"Wrote {target}")


main()
