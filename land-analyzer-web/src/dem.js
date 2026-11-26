// Дані для 3D-моделі: рельєф з AWS Terrain Tiles і супутниковий знімок ESRI.
//
// Висоти — ті самі тайли, той самий зум і та сама білінійна вибірка, що в
// ElevationApiService на бекенді, тож висота центру на 3D-моделі збігається
// з карткою результату. Обидва сервери віддають CORS-заголовки, тому
// пікселі можна читати з canvas у браузері.

const TILE = 256;
export const DEM_ZOOM = 15; // має збігатися з ElevationApiService.ZOOM
const DEM_URL = (z, x, y) => `https://s3.amazonaws.com/elevation-tiles-prod/terrarium/${z}/${x}/${y}.png`;
const SAT_URL = (z, x, y) =>
  `https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/${z}/${y}/${x}`;

const lonToPx = (lon, z) => ((lon + 180) / 360) * 2 ** z * TILE;
const latToPx = (lat, z) => {
  const r = (lat * Math.PI) / 180;
  return ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2) * 2 ** z * TILE;
};

function loadImage(url) {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error(`не завантажено ${url}`));
    img.src = url;
  });
}

/** Тайли, що покривають прямокутник, зшиті в одне canvas. */
async function stitch(bbox, z, urlOf) {
  const tx0 = Math.floor(lonToPx(bbox.west, z) / TILE);
  const tx1 = Math.floor(lonToPx(bbox.east, z) / TILE);
  const ty0 = Math.floor(latToPx(bbox.north, z) / TILE);
  const ty1 = Math.floor(latToPx(bbox.south, z) / TILE);
  const canvas = document.createElement('canvas');
  canvas.width = (tx1 - tx0 + 1) * TILE;
  canvas.height = (ty1 - ty0 + 1) * TILE;
  const ctx = canvas.getContext('2d', { willReadFrequently: urlOf === DEM_URL });
  const jobs = [];
  for (let ty = ty0; ty <= ty1; ty++) {
    for (let tx = tx0; tx <= tx1; tx++) {
      jobs.push(loadImage(urlOf(z, tx, ty)).then(img => {
        ctx.drawImage(img, (tx - tx0) * TILE, (ty - ty0) * TILE);
      }));
    }
  }
  await Promise.all(jobs);
  return { canvas, ctx, originX: tx0 * TILE, originY: ty0 * TILE, z };
}

/**
 * Растр висот, що покриває прямокутник (з запасом у піксель для інтерполяції).
 * Висота закодована в кольорі: h = R·256 + G + B/256 − 32768.
 */
export async function loadDem(bbox) {
  // Запас на півпікселя: білінійна вибірка на краю бере сусідній піксель.
  const pad = 2 / 2 ** DEM_ZOOM;
  const { canvas, ctx, originX, originY } = await stitch(
    { west: bbox.west - pad, east: bbox.east + pad, north: bbox.north + pad, south: bbox.south - pad },
    DEM_ZOOM, DEM_URL);
  const { data } = ctx.getImageData(0, 0, canvas.width, canvas.height);
  const heights = new Float32Array(canvas.width * canvas.height);
  for (let i = 0; i < heights.length; i++) {
    heights[i] = data[i * 4] * 256 + data[i * 4 + 1] + data[i * 4 + 2] / 256 - 32768;
  }
  return { originX, originY, width: canvas.width, height: canvas.height, heights };
}

/** Білінійна вибірка — як ElevationApiService.getElevation на бекенді. */
export function sampleDem(dem, lat, lon) {
  const px = lonToPx(lon, DEM_ZOOM) - 0.5 - dem.originX;
  const py = latToPx(lat, DEM_ZOOM) - 0.5 - dem.originY;
  const x0 = Math.max(0, Math.min(dem.width - 2, Math.floor(px)));
  const y0 = Math.max(0, Math.min(dem.height - 2, Math.floor(py)));
  const tx = px - x0;
  const ty = py - y0;
  const at = (x, y) => dem.heights[y * dem.width + x];
  const top = at(x0, y0) * (1 - tx) + at(x0 + 1, y0) * tx;
  const bottom = at(x0, y0 + 1) * (1 - tx) + at(x0 + 1, y0 + 1) * tx;
  return top * (1 - ty) + bottom * ty;
}

/**
 * Супутниковий знімок прямокутника одним canvas і функція текстурних
 * координат для точки. Зум — найбільший, за якого вистачає 16 тайлів, але
 * не вище 17: на 18-му ESRI в частині регіонів віддає заглушку замість знімка.
 */
export async function loadSatellite(bbox) {
  let z = 17;
  while (z > 12) {
    const nx = Math.floor(lonToPx(bbox.east, z) / TILE) - Math.floor(lonToPx(bbox.west, z) / TILE) + 1;
    const ny = Math.floor(latToPx(bbox.south, z) / TILE) - Math.floor(latToPx(bbox.north, z) / TILE) + 1;
    if (nx * ny <= 16) break;
    z--;
  }
  const { canvas, originX, originY } = await stitch(bbox, z, SAT_URL);
  return {
    canvas,
    uv: (lat, lon) => [
      (lonToPx(lon, z) - originX) / canvas.width,
      1 - (latToPx(lat, z) - originY) / canvas.height,
    ],
  };
}

const ASPECTS = ['північ', 'північний схід', 'схід', 'південний схід',
  'південь', 'південний захід', 'захід', 'північний захід'];

/**
 * Статистика рельєфу ділянки за точками всередині неї (x — схід, y — північ, м).
 * Ухил і напрям — площина, підігнана методом найменших квадратів; так одна
 * випадкова точка не визначає результат, як було з чотирма кутами.
 */
export function reliefStats(samples) {
  if (samples.length < 3) return null;
  let min = Infinity, max = -Infinity;
  let sx = 0, sy = 0, sh = 0;
  for (const s of samples) {
    min = Math.min(min, s.h);
    max = Math.max(max, s.h);
    sx += s.x; sy += s.y; sh += s.h;
  }
  const n = samples.length;
  const mx = sx / n, my = sy / n, mh = sh / n;
  let sxx = 0, syy = 0, sxy = 0, sxh = 0, syh = 0;
  for (const s of samples) {
    const dx = s.x - mx, dy = s.y - my, dh = s.h - mh;
    sxx += dx * dx; syy += dy * dy; sxy += dx * dy; sxh += dx * dh; syh += dy * dh;
  }
  const det = sxx * syy - sxy * sxy;
  const a = det ? (sxh * syy - syh * sxy) / det : 0; // зростання висоти на схід, м/м
  const b = det ? (syh * sxx - sxh * sxy) / det : 0; // зростання висоти на північ, м/м
  const slopeDeg = (Math.atan(Math.hypot(a, b)) * 180) / Math.PI;
  // Найкрутіший спуск — проти градієнта; азимут від півночі за годинниковою стрілкою.
  const aspectDeg = ((Math.atan2(-a, -b) * 180) / Math.PI + 360) % 360;
  return {
    min, max, delta: max - min, slopeDeg,
    aspectName: slopeDeg < 0.2 ? null : ASPECTS[Math.round(aspectDeg / 45) % 8],
  };
}
