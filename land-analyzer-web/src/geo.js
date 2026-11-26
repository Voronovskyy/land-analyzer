// Геометричні розрахунки для намальованої ділянки.
// Площа — та сама формула, що в GeoAnalysisUtil на бекенді, щоб у режимі
// малювання показувалось рівно те число, яке потім порахує сервер.

// Еліпсоїд WGS84.
const A = 6378137.0;
const F = 1 / 298.257223563;
const E2 = F * (2 - F);
const E = Math.sqrt(E2);
const RAD = Math.PI / 180;

/** y = a·q(φ)/2 — ордината рівновеликої циліндричної проєкції (Snyder 1987, 3-12, 10-15). */
function authalicY(latDeg) {
  const s = Math.sin(latDeg * RAD);
  const q = (1 - E2) * (s / (1 - E2 * s * s) - Math.log((1 - E * s) / (1 + E * s)) / (2 * E));
  return (A * q) / 2;
}

/** Різниця довгот у [-180; 180), щоб ділянка на антимеридіані не «розірвалась». */
const lonOffset = (lon, lon0) => ((((lon - lon0 + 540) % 360) + 360) % 360) - 180;

/**
 * Площа полігону в м² на еліпсоїді WGS84: формула Гаусса в рівновеликій
 * проєкції. Координати — відносно першої точки, щоб не губити точність.
 */
export function polygonAreaM2(points) {
  if (!points || points.length < 3) return 0;

  const y0 = authalicY(points[0].lat);
  const lon0 = points[0].lng;
  let sum = 0;
  for (let i = 0; i < points.length; i++) {
    const j = (i + 1) % points.length;
    const xi = A * lonOffset(points[i].lng, lon0) * RAD;
    const yi = authalicY(points[i].lat) - y0;
    const xj = A * lonOffset(points[j].lng, lon0) * RAD;
    const yj = authalicY(points[j].lat) - y0;
    sum += xi * yj - xj * yi;
  }
  return Math.abs(sum) / 2;
}

/** Метри на градус широти й довготи на еліпсоїді WGS84 — для локальних координат 3D. */
export function metersPerDegree(lat) {
  const phi = lat * RAD;
  const w = 1 - E2 * Math.sin(phi) ** 2;
  return {
    lat: ((A * (1 - E2)) / (w * Math.sqrt(w))) * RAD,
    lon: (A / Math.sqrt(w)) * Math.cos(phi) * RAD,
  };
}

/** Довжина сторони, м — та сама формула, що GeoAnalysisUtil.calculatePerimeter. */
export function edgeLengthM(p, q) {
  const k = metersPerDegree((p.lat + q.lat) / 2);
  return Math.hypot((q.lat - p.lat) * k.lat, lonOffset(q.lng, p.lng) * k.lon);
}

/** Чи всередині полігону точка (промінь вправо, парність перетинів). */
export function pointInPolygon(lat, lng, points) {
  let inside = false;
  for (let i = 0, j = points.length - 1; i < points.length; j = i++) {
    const a = points[i], b = points[j];
    if ((a.lat > lat) !== (b.lat > lat)
        && lng < ((b.lng - a.lng) * (lat - a.lat)) / (b.lat - a.lat) + a.lng) {
      inside = !inside;
    }
  }
  return inside;
}

/**
 * Формат, який розуміє POST /api/search:
 * "lat,lon; lat,lon; ..." — бекенд розпізнає його за наявністю ',' і ';'.
 * Шість знаків після коми — це ~11 см, більше не має сенсу.
 */
export function pointsToQuery(points) {
  return points.map(p => `${p.lat.toFixed(6)},${p.lng.toFixed(6)}`).join('; ');
}

/** Чи перетинаються самі себе сторони полігону (даватиме хибну площу). */
export function hasSelfIntersection(points) {
  const n = points.length;
  if (n < 4) return false;
  for (let i = 0; i < n; i++) {
    for (let j = i + 1; j < n; j++) {
      // Сусідні сторони завжди мають спільну вершину — це не перетин.
      if (j === i || (j + 1) % n === i || (i + 1) % n === j) continue;
      if (segmentsIntersect(points[i], points[(i + 1) % n], points[j], points[(j + 1) % n])) {
        return true;
      }
    }
  }
  return false;
}

function segmentsIntersect(p1, p2, p3, p4) {
  const d = (p2.lng - p1.lng) * (p4.lat - p3.lat) - (p2.lat - p1.lat) * (p4.lng - p3.lng);
  if (Math.abs(d) < 1e-12) return false;
  const t = ((p3.lng - p1.lng) * (p4.lat - p3.lat) - (p3.lat - p1.lat) * (p4.lng - p3.lng)) / d;
  const u = ((p3.lng - p1.lng) * (p2.lat - p1.lat) - (p3.lat - p1.lat) * (p2.lng - p1.lng)) / d;
  return t > 0 && t < 1 && u > 0 && u < 1;
}
