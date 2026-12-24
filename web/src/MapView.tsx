import type { FeatureCollection } from "geojson";
import * as maplibregl from "maplibre-gl";
import "maplibre-gl/dist/maplibre-gl.css";
import workerUrl from "maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url";
import { useEffect, useRef, useState } from "react";
import type { City, Place, Zone } from "./api";

maplibregl.setWorkerUrl(workerUrl);

type Props = {
  city: City;
  zones: Zone[];
  place?: Place | null;
  drawing?: Place[];
  /** How close people can zoom in. The tile server sees which part of the map is open. */
  maxZoom: number;
  onPick: (place: Place) => void;
};

const collection = (features: FeatureCollection["features"]): FeatureCollection => ({
  type: "FeatureCollection",
  features,
});

export function MapView({ city, zones, place = null, drawing = [], maxZoom, onPick }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const [map, setMap] = useState<maplibregl.Map | null>(null);
  const [failed, setFailed] = useState(false);
  const pick = useRef(onPick);
  pick.current = onPick;

  useEffect(() => {
    if (!box.current) return;
    const [west, south, east, north] = city.bbox;
    let created: maplibregl.Map;
    try {
      created = new maplibregl.Map({
        container: box.current,
        bounds: [west, south, east, north],
        maxZoom,
        cooperativeGestures: true,
        style: {
          version: 8,
          sources: {
            osm: {
              type: "raster",
              tiles: ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
              tileSize: 256,
              maxzoom: 19,
              attribution:
                '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
            },
          },
          layers: [{ id: "osm", type: "raster", source: "osm", paint: { "raster-saturation": -0.6 } }],
        },
      });
    } catch {
      setFailed(true);
      return;
    }
    created.addControl(new maplibregl.NavigationControl({ showCompass: false }));
    created.on("click", (event) => pick.current({ lat: event.lngLat.lat, lon: event.lngLat.lng }));
    created.on("load", () => {
      const danger: maplibregl.ExpressionSpecification = ["==", ["get", "severity"], "danger"];
      created.addSource("zones", { type: "geojson", data: collection([]) });
      created.addSource("drawing", { type: "geojson", data: collection([]) });
      created.addLayer({
        id: "zone-fill",
        type: "fill",
        source: "zones",
        paint: { "fill-color": ["case", danger, "#b42318", "#b45309"], "fill-opacity": 0.28 },
      });
      created.addLayer({
        id: "zone-danger",
        type: "line",
        source: "zones",
        filter: danger,
        paint: { "line-color": "#8f1d14", "line-width": 3 },
      });
      created.addLayer({
        id: "zone-caution",
        type: "line",
        source: "zones",
        filter: ["!", danger],
        paint: { "line-color": "#8a4207", "line-width": 2, "line-dasharray": [3, 2] },
      });
      created.addLayer({
        id: "drawing-line",
        type: "line",
        source: "drawing",
        paint: { "line-color": "#0f5c57", "line-width": 3 },
      });
      created.addLayer({
        id: "drawing-points",
        type: "circle",
        source: "drawing",
        filter: ["==", ["geometry-type"], "Point"],
        paint: { "circle-radius": 6, "circle-color": "#fff", "circle-stroke-color": "#0f5c57", "circle-stroke-width": 3 },
      });
      setMap(created);
    });
    return () => {
      setMap(null);
      created.remove();
    };
  }, [city, maxZoom]);

  useEffect(() => {
    const features = zones.map((zone) => ({ ...zone, properties: { severity: zone.properties.severity } }));
    map?.getSource<maplibregl.GeoJSONSource>("zones")?.setData(collection(features));
  }, [map, zones]);

  useEffect(() => {
    const line = drawing.map(({ lat, lon }) => [lon, lat]);
    const first = line[0];
    const shape =
      first && line.length > 1
        ? [{ type: "Feature" as const, properties: {}, geometry: { type: "LineString" as const, coordinates: line.length > 2 ? [...line, first] : line } }]
        : [];
    const points = line.map((at) => ({
      type: "Feature" as const,
      properties: {},
      geometry: { type: "Point" as const, coordinates: at },
    }));
    map?.getSource<maplibregl.GeoJSONSource>("drawing")?.setData(collection([...shape, ...points]));
  }, [map, drawing]);

  // The map never moves to the person: close-up map tiles would tell the tile server where they are.
  useEffect(() => {
    if (!map || !place) return;
    const marker = new maplibregl.Marker({ color: "#0f5c57" }).setLngLat([place.lon, place.lat]).addTo(map);
    return () => {
      marker.remove();
    };
  }, [map, place]);

  if (failed) return <p className="map map-failed">The map can't open here. Everything else still works.</p>;
  return <div ref={box} className="map" role="region" aria-label={`Map of ${city.name}`} />;
}
