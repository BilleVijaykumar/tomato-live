"use client";

import { useEffect, useRef } from "react";
import L from "leaflet";

interface Point {
  lat: number;
  lng: number;
}

interface LiveMapProps {
  restaurant?: Point | null;
  customer: Point;
  rider?: Point | null;
  restaurantName?: string;
}

export default function LiveMap({ restaurant, customer, rider, restaurantName }: LiveMapProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const mapRef = useRef<L.Map | null>(null);
  const restMarkerRef = useRef<L.Marker | null>(null);
  const custMarkerRef = useRef<L.Marker | null>(null);
  const riderMarkerRef = useRef<L.Marker | null>(null);
  const routeLineRef = useRef<L.Polyline | null>(null);

  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;

    const map = L.map(containerRef.current, {
      center: [customer.lat, customer.lng],
      zoom: 14,
      zoomControl: true,
    });

    L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
      attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
      maxZoom: 19,
    }).addTo(map);

    mapRef.current = map;

    return () => {
      map.remove();
      mapRef.current = null;
      restMarkerRef.current = null;
      custMarkerRef.current = null;
      riderMarkerRef.current = null;
      routeLineRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;

    const custIcon = L.divIcon({
      className: "",
      html: `<div style="display:flex;align-items:center;justify-content:center;width:30px;height:30px;border-radius:9999px;background:#16a34a;color:#fff;border:3px solid #fff;box-shadow:0 4px 14px rgba(22,163,74,0.45);font-size:13px;font-weight:800;">H</div>`,
      iconSize: [30, 30],
      iconAnchor: [15, 15],
    });

    if (!custMarkerRef.current) {
      custMarkerRef.current = L.marker([customer.lat, customer.lng], { icon: custIcon })
        .addTo(map)
        .bindPopup("<b>Delivery Location</b>");
    } else {
      custMarkerRef.current.setLatLng([customer.lat, customer.lng]);
    }

    if (restaurant) {
      const restIcon = L.divIcon({
        className: "",
        html: `<div style="display:flex;align-items:center;justify-content:center;width:30px;height:30px;border-radius:10px;background:#171717;color:#fff;border:3px solid #fff;box-shadow:0 4px 14px rgba(0,0,0,0.35);font-size:12px;font-weight:800;">R</div>`,
        iconSize: [30, 30],
        iconAnchor: [15, 15],
      });
      if (!restMarkerRef.current) {
        restMarkerRef.current = L.marker([restaurant.lat, restaurant.lng], { icon: restIcon })
          .addTo(map)
          .bindPopup(`<b>${restaurantName ?? "Restaurant"}</b>`);
      } else {
        restMarkerRef.current.setLatLng([restaurant.lat, restaurant.lng]);
      }
    }

    if (rider) {
      const riderIcon = L.divIcon({
        className: "",
        html: `<div style="position:relative;width:38px;height:38px;display:flex;align-items:center;justify-content:center;">
          <span class="rider-pulse-ring" style="position:absolute;inset:0;border-radius:9999px;background:rgba(240,68,56,0.35);"></span>
          <span style="position:relative;display:flex;align-items:center;justify-content:center;width:30px;height:30px;border-radius:9999px;background:#f04438;color:#fff;border:3px solid #fff;box-shadow:0 4px 16px rgba(240,68,56,0.55);font-size:12px;font-weight:800;">B</span>
        </div>`,
        iconSize: [38, 38],
        iconAnchor: [19, 19],
      });
      if (!riderMarkerRef.current) {
        riderMarkerRef.current = L.marker([rider.lat, rider.lng], { icon: riderIcon })
          .addTo(map)
          .bindPopup("<b>Live Rider Location</b>");
      } else {
        riderMarkerRef.current.setLatLng([rider.lat, rider.lng]);
      }
    }

    const linePoints: [number, number][] = [];
    if (restaurant) linePoints.push([restaurant.lat, restaurant.lng]);
    if (rider) linePoints.push([rider.lat, rider.lng]);
    linePoints.push([customer.lat, customer.lng]);

    if (routeLineRef.current) {
      routeLineRef.current.setLatLngs(linePoints);
    } else if (linePoints.length >= 2) {
      routeLineRef.current = L.polyline(linePoints, {
        color: "#f04438",
        weight: 3.5,
        dashArray: "8 8",
        opacity: 0.85,
      }).addTo(map);
    }

    if (linePoints.length >= 2) {
      const bounds = L.latLngBounds(linePoints);
      map.fitBounds(bounds, { padding: [48, 48], maxZoom: 16 });
    } else {
      map.setView([customer.lat, customer.lng], 14);
    }
  }, [restaurant, customer, rider, restaurantName]);

  return (
    <div
      ref={containerRef}
      className="h-[380px] w-full rounded-2xl overflow-hidden border border-black/[0.06] sm:h-[440px]"
    />
  );
}
