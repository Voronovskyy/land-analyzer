import { useEffect, useMemo, useRef, useState } from 'react';
import {
  BufferAttribute, BufferGeometry, CanvasTexture, Color, DirectionalLight, DoubleSide, HemisphereLight,
  Mesh, MeshLambertMaterial, PerspectiveCamera, Scene, SphereGeometry, SRGBColorSpace, WebGLRenderer,
} from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { Line2 } from 'three/examples/jsm/lines/Line2.js';
import { LineGeometry } from 'three/examples/jsm/lines/LineGeometry.js';
import { LineMaterial } from 'three/examples/jsm/lines/LineMaterial.js';
import { CSS2DObject, CSS2DRenderer } from 'three/examples/jsm/renderers/CSS2DRenderer.js';
import { downloadUrl } from '../api';
import { loadDem, loadSatellite, reliefStats, sampleDem } from '../dem';
import { formatNumber } from '../format';
import { edgeLengthM, metersPerDegree, pointInPolygon } from '../geo';

// Послідовна шкала висот: один відтінок від світлого (низько) до темного (високо).
const RAMP_LOW = new Color('#dcefe3');
const RAMP_HIGH = new Color('#1b5e3a');
const MAX_EXAGGERATION = 20;

/**
 * Сцена three.js поза React: рельєф з DEM, супутниковий знімок як текстура,
 * межі ділянки, підписи сторін. Локальні координати — метри від центру
 * ділянки: x — схід, z — південь, y — висота.
 */
function createView(host, points, { onHeading }) {
  const lats = points.map(p => p.lat);
  const lngs = points.map(p => p.lng);
  const center = {
    lat: (Math.min(...lats) + Math.max(...lats)) / 2,
    lng: (Math.min(...lngs) + Math.max(...lngs)) / 2,
  };
  const k = metersPerDegree(center.lat);
  const local = (lat, lng) => ({ x: (lng - center.lng) * k.lon, z: (center.lat - lat) * k.lat });
  const spanX = (Math.max(...lngs) - Math.min(...lngs)) * k.lon;
  const spanZ = (Math.max(...lats) - Math.min(...lats)) * k.lat;
  const size = Math.max(spanX, spanZ, 20);
  // Запас навколо ділянки — щоб було видно, як вона лежить у рельєфі.
  const margin = Math.max(25, size * 0.25);
  const halfX = spanX / 2 + margin;
  const halfZ = spanZ / 2 + margin;
  const bbox = {
    west: center.lng - halfX / k.lon, east: center.lng + halfX / k.lon,
    south: center.lat - halfZ / k.lat, north: center.lat + halfZ / k.lat,
  };

  const scene = new Scene();
  scene.background = new Color('#eef2f5');
  const camera = new PerspectiveCamera(40, 1, 0.5, size * 60);
  // preserveDrawingBuffer — щоб «Зберегти зображення» могло прочитати кадр.
  const renderer = new WebGLRenderer({ antialias: true, preserveDrawingBuffer: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.outputColorSpace = SRGBColorSpace;
  host.appendChild(renderer.domElement);
  const labelRenderer = new CSS2DRenderer();
  labelRenderer.domElement.className = 'threed-labels';
  host.appendChild(labelRenderer.domElement);

  scene.add(new HemisphereLight(0xffffff, 0x8a8f99, 1.1));
  // Світло з північного заходу, як у класичній відмивці рельєфу.
  const sun = new DirectionalLight(0xffffff, 1.5);
  sun.position.set(-size, size * 1.6, -size);
  scene.add(sun);

  const controls = new OrbitControls(camera, renderer.domElement);
  controls.enableDamping = true;
  controls.maxPolarAngle = Math.PI * 0.47; // не опускатись під землю
  // Розмір усього блоку з запасом навколо ділянки — від нього рахуємо камеру.
  const extent = 2 * Math.max(halfX, halfZ);
  controls.minDistance = extent * 0.25;
  controls.maxDistance = extent * 4;
  controls.addEventListener('change', () => onHeading(controls.getAzimuthalAngle()));

  const resetView = () => {
    // Спершу гасимо інерцію після перетягування: інакше камера «доїжджала»
    // ще кілька кадрів і зсувалась уже після скидання.
    controls.enableDamping = false;
    controls.update();
    const d = extent * 1.6; // увесь блок у кадрі, а не лише ділянка
    camera.position.set(d * 0.55, d * 0.6, d * 0.75); // з південного сходу
    controls.target.set(0, 0, 0);
    controls.update();
    controls.enableDamping = true;
  };
  resetView();

  const lineMaterial = new LineMaterial({ color: 0xe74c3c, linewidth: 3 });
  const resize = () => {
    const { clientWidth: w, clientHeight: h } = host;
    if (!w || !h) return;
    renderer.setSize(w, h);
    labelRenderer.setSize(w, h);
    lineMaterial.resolution.set(w, h);
    camera.aspect = w / h;
    camera.updateProjectionMatrix();
  };
  const observer = new ResizeObserver(resize);
  observer.observe(host);
  resize();

  let frame = 0;
  const tick = () => {
    controls.update();
    renderer.render(scene, camera);
    labelRenderer.render(scene, camera);
    frame = requestAnimationFrame(tick);
  };
  tick();

  let model = null; // усе, що залежить від перебільшення висот

  function build(dem, sat) {
    const seg = Math.max(32, Math.min(128, Math.round((2 * Math.max(halfX, halfZ)) / 3)));
    const n = seg + 1;
    const flat = !dem;
    const heights = new Float32Array(n * n);
    const positions = new Float32Array(n * n * 3);
    const uvs = new Float32Array(n * n * 2);
    const samples = [];
    for (let i = 0; i < n; i++) {
      for (let j = 0; j < n; j++) {
        const lat = bbox.north - (i / seg) * (bbox.north - bbox.south);
        const lng = bbox.west + (j / seg) * (bbox.east - bbox.west);
        const v = i * n + j;
        heights[v] = flat ? 0 : sampleDem(dem, lat, lng);
        const p = local(lat, lng);
        positions[v * 3] = p.x;
        positions[v * 3 + 2] = p.z;
        if (sat) [uvs[v * 2], uvs[v * 2 + 1]] = sat.uv(lat, lng);
        if (!flat && pointInPolygon(lat, lng, points)) samples.push({ x: p.x, y: -p.z, h: heights[v] });
      }
    }
    // Мала ділянка може не накрити жодного вузла сітки — тоді рахуємо за її кутами.
    if (!flat && samples.length < 3) {
      for (const pt of points) {
        const p = local(pt.lat, pt.lng);
        samples.push({ x: p.x, y: -p.z, h: sampleDem(dem, pt.lat, pt.lng) });
      }
    }
    let min = Infinity, max = -Infinity;
    for (const h of heights) { min = Math.min(min, h); max = Math.max(max, h); }
    const range = Math.max(max - min, 0.01);

    const colors = new Float32Array(n * n * 3);
    const c = new Color();
    for (let v = 0; v < n * n; v++) {
      c.lerpColors(RAMP_LOW, RAMP_HIGH, (heights[v] - min) / range);
      colors[v * 3] = c.r; colors[v * 3 + 1] = c.g; colors[v * 3 + 2] = c.b;
    }
    const index = [];
    for (let i = 0; i < seg; i++) {
      for (let j = 0; j < seg; j++) {
        const a = i * n + j, b = a + 1, d = a + n, e = d + 1;
        index.push(a, d, b, b, d, e);
      }
    }
    const terrainGeometry = new BufferGeometry();
    terrainGeometry.setAttribute('position', new BufferAttribute(positions, 3));
    terrainGeometry.setAttribute('uv', new BufferAttribute(uvs, 2));
    terrainGeometry.setAttribute('color', new BufferAttribute(colors, 3));
    terrainGeometry.setIndex(index);
    const texture = sat ? new CanvasTexture(sat.canvas) : null;
    if (texture) {
      texture.colorSpace = SRGBColorSpace;
      texture.anisotropy = renderer.capabilities.getMaxAnisotropy();
    }
    const terrain = new Mesh(terrainGeometry, new MeshLambertMaterial({ map: texture, vertexColors: !texture }));
    scene.add(terrain);

    // «Борти» блоку: від краю поверхні вниз до основи — модель читається як макет.
    const rim = [];
    for (let j = 0; j < seg; j++) rim.push(j);
    for (let i = 0; i < seg; i++) rim.push(i * n + seg);
    for (let j = seg; j > 0; j--) rim.push(seg * n + j);
    for (let i = seg; i > 0; i--) rim.push(i * n);
    const skirtPositions = new Float32Array(rim.length * 2 * 3);
    const skirtIndex = [];
    rim.forEach((v, r) => {
      skirtPositions[r * 6] = skirtPositions[r * 6 + 3] = positions[v * 3];
      skirtPositions[r * 6 + 2] = skirtPositions[r * 6 + 5] = positions[v * 3 + 2];
      const next = (r + 1) % rim.length;
      skirtIndex.push(r * 2, next * 2, r * 2 + 1, next * 2, next * 2 + 1, r * 2 + 1);
    });
    const skirtGeometry = new BufferGeometry();
    skirtGeometry.setAttribute('position', new BufferAttribute(skirtPositions, 3));
    skirtGeometry.setIndex(skirtIndex);
    const skirt = new Mesh(skirtGeometry, new MeshLambertMaterial({ color: '#8d7b68', side: DoubleSide }));
    scene.add(skirt);

    // Межі ділянки, «натягнуті» на рельєф: кожна сторона поділена на відрізки ~2 м.
    const outline = [];
    points.forEach((pt, idx) => {
      const nextPt = points[(idx + 1) % points.length];
      const steps = Math.max(1, Math.ceil(edgeLengthM(pt, nextPt) / 2));
      for (let s = 0; s < steps; s++) {
        const lat = pt.lat + ((nextPt.lat - pt.lat) * s) / steps;
        const lng = pt.lng + ((nextPt.lng - pt.lng) * s) / steps;
        outline.push({ ...local(lat, lng), h: flat ? 0 : sampleDem(dem, lat, lng) });
      }
    });
    outline.push(outline[0]);
    const lineGeometry = new LineGeometry();
    const line = new Line2(lineGeometry, lineMaterial);
    scene.add(line);

    const pegGeometry = new SphereGeometry(Math.max(0.6, size * 0.008), 12, 8);
    const pegMaterial = new MeshLambertMaterial({ color: '#ffffff' });
    const pegs = points.map(pt => {
      const peg = new Mesh(pegGeometry, pegMaterial);
      scene.add(peg);
      return { peg, ...local(pt.lat, pt.lng), h: flat ? 0 : sampleDem(dem, pt.lat, pt.lng) };
    });

    const labels = points.map((pt, idx) => {
      const nextPt = points[(idx + 1) % points.length];
      const mid = { lat: (pt.lat + nextPt.lat) / 2, lng: (pt.lng + nextPt.lng) / 2 };
      const div = document.createElement('div');
      div.className = 'threed-edge-label';
      div.textContent = `${formatNumber(edgeLengthM(pt, nextPt), 0)} м`;
      const label = new CSS2DObject(div);
      scene.add(label);
      return { label, ...local(mid.lat, mid.lng), h: flat ? 0 : sampleDem(dem, mid.lat, mid.lng) };
    });

    model = {
      seg, n, heights, min, positions, terrain, terrainGeometry, texture, rim, skirtGeometry,
      outline, line, lineGeometry, pegs, labels, depth: Math.max(2, size * 0.05),
    };

    // Справжній масштаб за замовчуванням: перебільшення користувач вмикає сам.
    return { stats: flat ? null : reliefStats(samples), exaggeration: 1, hasTexture: !!texture };
  }

  function setExaggeration(e) {
    if (!model) return;
    const { heights, min, positions, terrainGeometry, n, rim, skirtGeometry, depth } = model;
    const y = h => (h - min) * e;
    for (let v = 0; v < n * n; v++) positions[v * 3 + 1] = y(heights[v]);
    terrainGeometry.attributes.position.needsUpdate = true;
    terrainGeometry.computeVertexNormals();
    terrainGeometry.computeBoundingSphere();

    const skirt = skirtGeometry.attributes.position.array;
    rim.forEach((v, r) => {
      skirt[r * 6 + 1] = positions[v * 3 + 1];
      skirt[r * 6 + 4] = -depth;
    });
    skirtGeometry.attributes.position.needsUpdate = true;
    skirtGeometry.computeVertexNormals();
    skirtGeometry.computeBoundingSphere();

    // Лінія й позначки трохи над поверхнею, щоб не «тонули» в ній.
    const lift = 0.25 + 0.02 * e;
    model.lineGeometry.setPositions(model.outline.flatMap(p => [p.x, y(p.h) + lift, p.z]));
    model.line.computeLineDistances();
    model.pegs.forEach(p => p.peg.position.set(p.x, y(p.h) + lift, p.z));
    model.labels.forEach(l => l.label.position.set(l.x, y(l.h) + lift + size * 0.03, l.z));
  }

  function setMode(mode) {
    if (!model) return;
    const material = model.terrain.material;
    const satellite = mode === 'satellite' && model.texture;
    material.map = satellite ? model.texture : null;
    material.vertexColors = !satellite;
    material.needsUpdate = true;
  }

  function snapshot() {
    renderer.render(scene, camera);
    return renderer.domElement.toDataURL('image/png');
  }

  function dispose() {
    cancelAnimationFrame(frame);
    observer.disconnect();
    controls.dispose();
    scene.traverse(obj => {
      obj.geometry?.dispose();
      if (obj.material) {
        obj.material.map?.dispose();
        obj.material.dispose();
      }
    });
    renderer.dispose();
    host.replaceChildren();
  }

  return { bbox, spanX, spanZ, build, setExaggeration, setMode, resetView, snapshot, dispose };
}

/**
 * 3D-модель ділянки: справжній рельєф (AWS Terrain Tiles), супутниковий знімок
 * поверх нього, межі й довжини сторін. Площа, периметр і висота центру —
 * з бекенду, ті самі, що в картці результату.
 */
export default function ThreeDView({ boundaries, lat, lon, elevation, areaM2, perimeterM, onClose }) {
  const hostRef = useRef(null);
  const viewRef = useRef(null);
  const [status, setStatus] = useState('loading');
  const [notes, setNotes] = useState([]);
  const [stats, setStats] = useState(null);
  const [hasTexture, setHasTexture] = useState(false);
  const [mode, setMode] = useState('satellite');
  const [exaggeration, setExaggeration] = useState(1);
  const [heading, setHeading] = useState(0);
  const [dims, setDims] = useState(null);

  const points = useMemo(
    () => (boundaries || []).map(b => ({ lat: b.lat ?? b.latitude, lng: b.lon ?? b.longitude })),
    [boundaries]);

  useEffect(() => {
    const onKey = e => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  useEffect(() => {
    if (points.length < 3 || !hostRef.current) return undefined;
    let cancelled = false;
    const view = createView(hostRef.current, points, { onHeading: setHeading });
    viewRef.current = view;
    setDims({ x: view.spanX, z: view.spanZ });
    Promise.allSettled([loadDem(view.bbox), loadSatellite(view.bbox)]).then(([demResult, satResult]) => {
      if (cancelled) return;
      const dem = demResult.status === 'fulfilled' ? demResult.value : null;
      const sat = satResult.status === 'fulfilled' ? satResult.value : null;
      const built = view.build(dem, sat);
      view.setExaggeration(built.exaggeration);
      view.setMode(built.hasTexture ? 'satellite' : 'elevation');
      setStats(built.stats);
      setHasTexture(built.hasTexture);
      setMode(built.hasTexture ? 'satellite' : 'elevation');
      setExaggeration(built.exaggeration);
      setNotes([
        ...(dem ? [] : ['Рельєф недоступний: сервер висот не відповів, модель пласка.']),
        ...(sat ? [] : ['Супутниковий знімок не завантажився — показано кольори висот.']),
      ]);
      setStatus('ready');
    });
    return () => {
      cancelled = true;
      view.dispose();
      viewRef.current = null;
    };
  }, [points]);

  useEffect(() => { viewRef.current?.setExaggeration(exaggeration); }, [exaggeration]);
  useEffect(() => { viewRef.current?.setMode(mode); }, [mode]);

  const saveImage = () => {
    const url = viewRef.current?.snapshot();
    if (url) downloadUrl(url, `3D-ділянка_${lat?.toFixed(5)}_${lon?.toFixed(5)}.png`);
  };

  if (points.length < 3) return null;

  return (
    <div className="threed-overlay" onMouseDown={e => { if (e.target === e.currentTarget) onClose(); }}>
      <div className="threed-window" role="dialog" aria-modal="true" aria-label="3D-модель ділянки">
        {/* Полотно three.js живе в порожньому div; накладки — сусіди, щоб React їх не стирав. */}
        <div className="threed-stage">
          <div className="threed-viewport" ref={hostRef} />
          {status === 'loading' && (
            <div className="threed-loading"><span className="spinner" aria-hidden="true" />Завантажуємо рельєф і знімок…</div>
          )}
          <div className="threed-compass" aria-hidden="true">
            <span style={{ transform: `rotate(${heading}rad)` }}>
              <svg width="22" height="22" viewBox="0 0 24 24"><path d="M12 2 17 14H7z" fill="#e74c3c" /><path d="M12 22 7 14h10z" fill="#95a5a6" /></svg>
            </span>
            <b>Пн</b>
          </div>
          <div className="threed-hint">Тягніть — обертати · коліщатко або два пальці — наблизити</div>
        </div>

        <aside className="threed-panel">
          <div className="threed-panel-head">
            <div>
              <h3>3D-модель ділянки</h3>
              <span className="threed-coords">{lat?.toFixed(5)}, {lon?.toFixed(5)}</span>
            </div>
            <button type="button" className="threed-close" onClick={onClose} aria-label="Закрити">×</button>
          </div>

          <div className="stat-grid threed-stats">
            <div className="stat-tile">
              <span className="stat-label">Площа</span>
              <span className="stat-value">{formatNumber(areaM2 / 10000, 4)} га</span>
            </div>
            <div className="stat-tile">
              <span className="stat-label">Периметр</span>
              <span className="stat-value">{formatNumber(perimeterM, 0)} м</span>
            </div>
            <div className="stat-tile">
              <span className="stat-label">Розміри</span>
              <span className="stat-value">{dims ? `${formatNumber(dims.x, 0)} × ${formatNumber(dims.z, 0)} м` : '—'}</span>
              <span className="stat-sub">захід–схід × північ–південь</span>
            </div>
            <div className="stat-tile">
              <span className="stat-label">Висота центру</span>
              <span className="stat-value">{elevation != null ? `${formatNumber(elevation, 1)} м` : 'н/д'}</span>
            </div>
            <div className="stat-tile">
              <span className="stat-label">Перепад у межах ділянки</span>
              <span className="stat-value">{stats ? `${formatNumber(stats.delta, 1)} м` : '—'}</span>
              {stats && <span className="stat-sub">{formatNumber(stats.min, 1)}–{formatNumber(stats.max, 1)} м</span>}
            </div>
            <div className="stat-tile">
              <span className="stat-label">Ухил</span>
              <span className="stat-value">{stats ? `${formatNumber(stats.slopeDeg, 1)}°` : '—'}</span>
              {stats && <span className="stat-sub">{stats.aspectName ? `схил на ${stats.aspectName}` : 'практично рівна'}</span>}
            </div>
          </div>

          <div className="threed-controls">
            <div className="threed-segmented" role="group" aria-label="Поверхня">
              <button type="button" className={mode === 'satellite' ? 'active' : ''}
                      onClick={() => setMode('satellite')} disabled={!hasTexture} aria-pressed={mode === 'satellite'}>
                Знімок
              </button>
              <button type="button" className={mode === 'elevation' ? 'active' : ''}
                      onClick={() => setMode('elevation')} aria-pressed={mode === 'elevation'}>
                Висоти
              </button>
            </div>
            {mode === 'elevation' && stats && (
              <div className="threed-legend">
                <span>{formatNumber(stats.min, 1)} м</span>
                <span className="threed-legend-bar" aria-hidden="true" />
                <span>{formatNumber(stats.max, 1)} м</span>
              </div>
            )}
            <label className="threed-slider">
              <span>Перебільшення висот <b>×{exaggeration}</b></span>
              <input type="range" min={1} max={MAX_EXAGGERATION} step={1} value={exaggeration}
                     onChange={e => setExaggeration(Number(e.target.value))} />
              <span className="threed-slider-hint">×1 — справжній масштаб. Числа в панелі від цього не змінюються.</span>
            </label>
            <div className="threed-actions">
              <button type="button" onClick={() => viewRef.current?.resetView()}>Скинути вид</button>
              <button type="button" onClick={saveImage}>Зберегти зображення</button>
            </div>
          </div>

          {notes.map(note => <p key={note} className="threed-note">{note}</p>)}
          <p className="threed-source">
            Висоти: AWS Terrain Tiles (SRTM, ~30 м). Знімок: Esri World Imagery.
            Ухил — площина, підігнана за всіма точками рельєфу в межах ділянки.
          </p>
        </aside>
      </div>
    </div>
  );
}
