#!/usr/bin/env python3
"""MotoPlay: builds the ride map styles (app/src/ridemapOn/assets/neon-night.json, neon-day.json).

Both themes share one layer list; only the palette differs. Edit the palettes
below, then run:  python3 -I scripts/ridemap_styles.py

The output is a plain Mapbox GL style (v8) on Mapbox Streets v8 and Mapbox
Traffic v1 tiles. The map screen loads it as asset://neon-night.json; you can
also upload it to Mapbox Studio to tweak it visually. Same styles as Neon Nav.
"""
import json
import pathlib

HERE = pathlib.Path(__file__).resolve().parent.parent / "app" / "src" / "ridemapOn" / "assets"

NIGHT = {
    "name": "Neon Nav Night",
    "background": "#1B1236",
    "park": "#1F4A35",
    "water": "#0E3B4A",
    "waterway": "#136070",
    "path": "#3A2350",
    "street": "#5A3160",
    "secondary": "#8A4A84",
    "main": "#ED93B1",
    "motorway": "#F27DA6",
    "building_low": "#2E1F57",
    "building_mid": "#4A3482",
    "building_tall": "#7F77DD",
    "building_opacity": 0.92,
    "label": "#F4C0D1",
    "label_halo": "#1B1236",
    "place": "#FFFFFF",
    "traffic_low": "#5DCAA5",
    "traffic_moderate": "#FAC775",
    "traffic_heavy": "#F0997B",
    "traffic_severe": "#E24B4A",
    "fog": {
        "range": [1.0, 12.0],
        "color": "#2A1645",
        "high-color": "#D4537E",
        "space-color": "#0B0618",
        "horizon-blend": 0.08,
        "star-intensity": 0.55,
    },
    "ambient": 0.45,
    "sun": 0.55,
}

DAY = {
    "name": "Neon Nav Day",
    "background": "#F7E6D4",
    "park": "#A9D46A",
    "water": "#8ED8E4",
    "waterway": "#7FCCDA",
    "path": "#FFF4EA",
    "street": "#FFFFFF",
    "secondary": "#FFD9A8",
    "main": "#F27DA6",
    "motorway": "#E0608E",
    "building_low": "#F6CDB6",
    "building_mid": "#E9B09A",
    "building_tall": "#C98BB9",
    "building_opacity": 0.95,
    "label": "#4B1528",
    "label_halo": "#FFFFFF",
    "place": "#26215C",
    "traffic_low": "#1D9E75",
    "traffic_moderate": "#EF9F27",
    "traffic_heavy": "#D85A30",
    "traffic_severe": "#A32D2D",
    "fog": {
        "range": [1.0, 12.0],
        "color": "#FCE1EC",
        "high-color": "#8FD3F2",
        "space-color": "#8FD3F2",
        "horizon-blend": 0.15,
        "star-intensity": 0.0,
    },
    "ambient": 0.6,
    "sun": 0.5,
}

FONT = ["DIN Pro Medium", "Arial Unicode MS Regular"]


def width(stops):
    """Road width that grows with zoom: stops = [(zoom, px), ...]."""
    expr = ["interpolate", ["exponential", 1.5], ["zoom"]]
    for z, w in stops:
        expr += [z, w]
    return expr


def road(layer_id, classes, color, stops, minzoom=0):
    return {
        "id": layer_id,
        "type": "line",
        "source": "streets",
        "source-layer": "road",
        "minzoom": minzoom,
        "filter": ["all",
                   ["match", ["get", "class"], classes, True, False],
                   ["!=", ["get", "structure"], "tunnel"]],
        "layout": {"line-cap": "round", "line-join": "round"},
        "paint": {"line-color": color, "line-width": width(stops)},
    }


def build(p):
    layers = [
        {"id": "background", "type": "background",
         "paint": {"background-color": p["background"]}},
        {"id": "landuse-park", "type": "fill", "source": "streets",
         "source-layer": "landuse",
         "filter": ["match", ["get", "class"],
                    ["park", "grass", "pitch", "cemetery", "wood", "scrub"], True, False],
         "paint": {"fill-color": p["park"]}},
        {"id": "water", "type": "fill", "source": "streets", "source-layer": "water",
         "paint": {"fill-color": p["water"]}},
        {"id": "waterway", "type": "line", "source": "streets", "source-layer": "waterway",
         "paint": {"line-color": p["waterway"], "line-width": width([(8, 0.5), (18, 6)])}},
        road("road-path", ["path", "pedestrian", "track"], p["path"],
             [(14, 0.5), (18, 3)], minzoom=14),
        road("road-street", ["street", "street_limited", "service"], p["street"],
             [(11, 0.4), (14, 2), (18, 14)], minzoom=11),
        road("road-secondary", ["secondary", "tertiary"], p["secondary"],
             [(8, 0.5), (14, 3.5), (18, 20)]),
        road("road-main", ["primary", "trunk"], p["main"],
             [(6, 0.6), (14, 5), (18, 28)]),
        road("road-motorway", ["motorway"], p["motorway"],
             [(5, 0.8), (14, 6), (18, 32)]),
        {"id": "traffic", "type": "line", "source": "traffic", "source-layer": "traffic",
         "minzoom": 10,
         "filter": ["!=", ["get", "congestion"], "unknown"],
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {
             "line-color": ["match", ["get", "congestion"],
                            "low", p["traffic_low"],
                            "moderate", p["traffic_moderate"],
                            "heavy", p["traffic_heavy"],
                            "severe", p["traffic_severe"],
                            p["traffic_low"]],
             "line-width": width([(10, 0.8), (14, 1.6), (18, 4)]),
             "line-offset": width([(10, 0.6), (14, 2), (18, 6)]),
             "line-opacity": 0.85,
         }},
        {"id": "building-3d", "type": "fill-extrusion", "source": "streets",
         "source-layer": "building", "minzoom": 14,
         "filter": ["==", ["get", "extrude"], "true"],
         "paint": {
             "fill-extrusion-color": ["interpolate", ["linear"], ["get", "height"],
                                      0, p["building_low"],
                                      25, p["building_mid"],
                                      80, p["building_tall"]],
             "fill-extrusion-height": ["interpolate", ["linear"], ["zoom"],
                                       14, 0, 15, ["get", "height"]],
             "fill-extrusion-base": ["get", "min_height"],
             "fill-extrusion-opacity": p["building_opacity"],
             "fill-extrusion-vertical-gradient": True,
         }},
        {"id": "road-label", "type": "symbol", "source": "streets", "source-layer": "road",
         "minzoom": 13,
         "filter": ["has", "name"],
         "layout": {
             "symbol-placement": "line",
             "text-field": ["coalesce", ["get", "name_en"], ["get", "name"]],
             "text-font": FONT,
             "text-size": ["interpolate", ["linear"], ["zoom"], 13, 10, 18, 15],
             "text-max-angle": 30,
         },
         "paint": {"text-color": p["label"], "text-halo-color": p["label_halo"],
                   "text-halo-width": 1.4}},
        {"id": "place-label", "type": "symbol", "source": "streets",
         "source-layer": "place_label",
         "filter": ["match", ["get", "class"], ["settlement", "settlement_subdivision"],
                    True, False],
         "layout": {
             "text-field": ["coalesce", ["get", "name_en"], ["get", "name"]],
             "text-font": FONT,
             "text-size": ["interpolate", ["linear"], ["zoom"], 8, 11, 15, 16],
             "text-transform": "uppercase",
             "text-letter-spacing": 0.08,
         },
         "paint": {"text-color": p["place"], "text-halo-color": p["label_halo"],
                   "text-halo-width": 1.6}},
    ]
    return {
        "version": 8,
        "name": p["name"],
        "glyphs": "mapbox://fonts/mapbox/{fontstack}/{range}.pbf",
        "projection": {"name": "mercator"},
        "fog": p["fog"],
        "lights": [
            {"id": "ambient", "type": "ambient",
             "properties": {"color": "#FFFFFF", "intensity": p["ambient"]}},
            {"id": "sun", "type": "directional",
             "properties": {"color": "#FFFFFF", "intensity": p["sun"],
                            "direction": [210, 40]}},
        ],
        "sources": {
            "streets": {"type": "vector", "url": "mapbox://mapbox.mapbox-streets-v8"},
            "traffic": {"type": "vector", "url": "mapbox://mapbox.mapbox-traffic-v1"},
        },
        "layers": layers,
    }


if __name__ == "__main__":
    for name, palette in (("neon-night.json", NIGHT), ("neon-day.json", DAY)):
        (HERE / name).write_text(json.dumps(build(palette), indent=2) + "\n")
        print("wrote", name)
