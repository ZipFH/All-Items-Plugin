"""
Builds src/main/resources/sprites.properties from a Minecraft client jar.

For every item it finds one texture that stands for the item (its flat item texture, or a face of
its block model) and writes "item_id=atlas sprite", for example:

    diamond=items item/diamond
    furnace=blocks block/furnace_front

The plugin shows that sprite in front of the item name in the boss bar. Only texture paths are
written, no image data: the player's own client draws the sprite.

Usage:  python tools/generate_sprites.py <path to client jar, e.g. .minecraft/versions/26.4/26.4.jar>
"""
import json
import sys
import zipfile
from pathlib import Path

ROOT = "assets/minecraft/"
# block model texture slots, best looking first
FACE_ORDER = ["all", "front", "side", "texture", "end", "top", "cross", "plant", "pane", "wool", "particle"]


def strip(ref):
    ref = ref.split(":", 1)[1] if ":" in ref else ref
    return ref


class Assets:
    def __init__(self, jar):
        self.zip = zipfile.ZipFile(jar)
        self.names = set(self.zip.namelist())
        self.cache = {}

    def json(self, path):
        if path not in self.cache:
            full = ROOT + path
            self.cache[path] = json.loads(self.zip.read(full)) if full in self.names else None
        return self.cache[path]

    def textures(self, model):
        """All texture slots of a model, merged over its parent chain, with #refs resolved."""
        chain = []
        while model:
            data = self.json("models/" + strip(model) + ".json")
            if data is None:
                break
            chain.append(data)
            model = data.get("parent")
        merged = {}
        for data in reversed(chain):
            for key, value in data.get("textures", {}).items():
                # a slot is either "ns:path" / "#ref" or {"sprite": "ns:path", ...}
                merged[key] = value.get("sprite") if isinstance(value, dict) else value
        resolved = {}
        for key, value in merged.items():
            seen = set()
            while isinstance(value, str) and value.startswith("#") and value not in seen:
                seen.add(value)
                value = merged.get(value[1:])
            if isinstance(value, str) and not value.startswith("#"):
                resolved[key] = strip(value)
        return resolved

    def has_texture(self, sprite):
        return ROOT + "textures/" + sprite + ".png" in self.names


def first_model(node):
    """Walks an item model definition to the model shown in the inventory: (model, tints, special)."""
    if not isinstance(node, dict):
        return None
    kind = strip(node.get("type", ""))
    if kind == "model":
        return node.get("model"), node.get("tints", []), False
    if kind == "special":
        return node.get("base"), [], True
    if kind == "composite":
        # several models drawn together (beds): one face of one part would look wrong
        for child in node.get("models", []):
            found = first_model(child)
            if found:
                return found[0], found[1], True
        return None
    for key in ("fallback", "on_false", "on_true"):
        found = first_model(node.get(key))
        if found:
            return found
    for case in node.get("cases", []) + node.get("entries", []):
        found = first_model(case.get("model"))
        if found:
            return found
    return None


def pick_layer(textures, tints):
    layers = sorted((k for k in textures if k.startswith("layer")), key=lambda k: int(k[5:]))
    if not layers:
        return None
    dyed = tints and strip(tints[0].get("type", "")) == "dye"
    if not dyed:
        # prefer a layer the game does not tint (the bottle of a potion, the shaft of a tipped arrow)
        for layer in layers:
            if int(layer[5:]) >= len(tints):
                return textures[layer]
    return textures[layers[0]]


def atlas_of(sprite):
    if sprite.startswith("item/"):
        return "items"
    if sprite.startswith("block/"):
        return "blocks"
    return None


def sprite_for(assets, item):
    definition = assets.json("items/" + item + ".json")
    if not definition:
        return None
    found = first_model(definition.get("model"))
    if not found:
        return None
    model, tints, special = found
    textures = assets.textures(model)
    sprite = pick_layer(textures, tints)
    if sprite is None:
        if special:
            # drawn by a special renderer (chests, heads, banners) or from several models (beds):
            # the model's textures would only show a stand-in like oak planks, so no icon
            return None
        sprite = next((textures[k] for k in FACE_ORDER if k in textures), None)
    if sprite is None or not assets.has_texture(sprite):
        return None
    atlas = atlas_of(sprite)
    return (atlas, sprite) if atlas else None


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    assets = Assets(sys.argv[1])
    items = sorted(Path(n).stem for n in assets.names if n.startswith(ROOT + "items/") and n.endswith(".json"))
    lines, missing = [], []
    for item in items:
        result = sprite_for(assets, item)
        if result:
            lines.append(f"{item}={result[0]} {result[1]}")
        else:
            missing.append(item)
    out = Path(__file__).resolve().parent.parent / "src/main/resources/sprites.properties"
    header = "# Generated by tools/generate_sprites.py from the Minecraft client jar. Do not edit by hand.\n"
    out.write_text(header + "\n".join(lines) + "\n", encoding="utf-8")
    print(f"{len(lines)} items with a sprite, {len(missing)} without:")
    print(" ".join(missing))


if __name__ == "__main__":
    main()
