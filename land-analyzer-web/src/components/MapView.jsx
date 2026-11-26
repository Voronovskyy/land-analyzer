import { useCallback, useEffect, useRef, useState } from 'react';
import { getMapHtml } from '../api';
import { waitForMap, getMap, renderDrawLayer, clearDrawLayer } from '../mapBridge';
import { pointsToQuery } from '../geo';
import DrawToolbar from './DrawToolbar';
import StartScreen from './StartScreen';

// Порожня карта для малювання «з нуля»: /api/map без boundaries та geoJson
// віддає чисту карту — MapHtmlBuilder просто пропускає рендер полігону.
// Центр — той самий, що map.default.* на бекенді (Львів).
const BLANK_MAP = { lat: 49.8397, lon: 24.0297 };
// Контролер жорстко ставить зум 16 — для пошуку своєї ділянки це надто близько,
// тому відсуваємо камеру вже після завантаження, через міст до карти.
const BLANK_MAP_ZOOM = 13;

export default function MapView({ data, drawMode, busy, onStartDraw, onCancelDraw, onFinishDraw, onExample, frameRef }) {
  const iframeRef = useRef(null);
  // Той самий iframe потрібен і згори: панель звіту перемикає через нього шари карти.
  const attachIframe = useCallback(el => {
    iframeRef.current = el;
    if (frameRef) frameRef.current = el;
  }, [frameRef]);
  const [loading, setLoading] = useState(false);
  const [points, setPoints] = useState([]);
  const [mapReady, setMapReady] = useState(0);

  const source = data || (drawMode ? BLANK_MAP : null);
  const isBlank = !data && drawMode;

  // ── Завантаження HTML карти ────────────────────────────────────────────
  useEffect(() => {
    if (!source) return;
    let cancelled = false;
    setLoading(true);

    getMapHtml(source)
      .then(html => {
        const iframe = iframeRef.current;
        if (cancelled || !iframe) return;
        const doc = iframe.contentDocument || iframe.contentWindow.document;
        doc.open();
        doc.write(html);
        doc.close();
        // Вміст перезаписано — старі посилання на map/шар малювання мертві.
        return waitForMap(iframe).then(({ map }) => {
          if (cancelled) return;
          if (isBlank) map.setZoom(BLANK_MAP_ZOOM);
          setMapReady(v => v + 1);
        });
      })
      .catch(console.error)
      .finally(() => { if (!cancelled) setLoading(false); });

    return () => { cancelled = true; };
  }, [source]); // eslint-disable-line react-hooks/exhaustive-deps

  // ── Клік по карті додає точку ──────────────────────────────────────────
  useEffect(() => {
    if (!drawMode || !mapReady) return;
    const ctx = getMap(iframeRef.current);
    if (!ctx) return;
    const { map } = ctx;
    // Вікно ділянки закриває середину карти, а перший клік по ній і закрив би
    // його, і поставив би зайву точку.
    map.closePopup();

    const onClick = e => setPoints(prev => [...prev, { lat: e.latlng.lat, lng: e.latlng.lng }]);
    map.on('click', onClick);
    map.getContainer().style.cursor = 'crosshair';

    return () => {
      map.off('click', onClick);
      const el = map.getContainer();
      if (el) el.style.cursor = '';
    };
  }, [drawMode, mapReady]);

  // ── Перемальовування намальованого ─────────────────────────────────────
  useEffect(() => {
    if (!mapReady) return;
    if (drawMode) renderDrawLayer(iframeRef.current, points);
    else clearDrawLayer(iframeRef.current);
  }, [points, drawMode, mapReady]);

  // Вихід з режиму малювання — точки більше не потрібні.
  useEffect(() => {
    if (!drawMode) setPoints([]);
  }, [drawMode]);

  const handleFinish = async () => {
    // Точки лишаємо доти, доки пошук не вдався: інакше невдала спроба
    // змусила б малювати все заново.
    const ok = await onFinishDraw(pointsToQuery(points));
    if (ok) setPoints([]);
  };

  // ── Порожній стан ──────────────────────────────────────────────────────
  if (!source) {
    return <StartScreen busy={busy} onExample={onExample} onStartDraw={onStartDraw} />;
  }

  return (
    <div className="map-container">
      {loading && <div className="map-overlay">Завантаження карти...</div>}
      <iframe
        ref={attachIframe}
        className="map-iframe"
        title="Leaflet Map"
        sandbox="allow-scripts allow-same-origin"
      />
      {drawMode ? (
        <DrawToolbar
          points={points}
          busy={busy}
          onUndo={() => setPoints(prev => prev.slice(0, -1))}
          onClear={() => setPoints([])}
          onFinish={handleFinish}
          onCancel={onCancelDraw}
        />
      ) : (
        <button className="map-draw-entry" onClick={onStartDraw}>
          Намалювати ділянку
        </button>
      )}
    </div>
  );
}
