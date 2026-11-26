import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import SearchBar from './components/SearchBar';
import MapView from './components/MapView';
import PricePanel from './components/PricePanel';
import PurposePanel from './components/PurposePanel';
import ReportPanel from './components/ReportPanel';
import { getWeightPresets, searchPlot } from './api';
import { placeLabel } from './format';
import { showBaseLayer } from './mapBridge';
import { FALLBACK_PRESETS, loadSavedWeights, saveWeights } from './weights';
import './App.css';

// three.js важить більше за весь інший застосунок, тому 3D вантажиться лише при відкритті.
const ThreeDView = lazy(() => import('./components/ThreeDView'));

export default function App() {
  const [searchData, setSearchData] = useState(null);
  // Текст пошуку тут, а не в SearchBar: приклад зі стартового екрана має в ньому з'явитись.
  const [query, setQuery] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [show3d, setShow3d] = useState(false);
  const [drawMode, setDrawMode] = useState(false);
  // Ваги задає картка «Призначення ділянки», а читає панель звіту.
  const [weights, setWeights] = useState(loadSavedWeights);
  const [presets, setPresets] = useState(FALLBACK_PRESETS);
  // Iframe карти: панель звіту через нього показує обраний шар на карті.
  const mapFrameRef = useRef(null);
  // Готові звіти сесії: їх показує панель звіту, а КП останнього для поточної
  // ділянки — картка результату.
  const [reports, setReports] = useState([]);
  const latestReport = searchData
    ? reports.find(r => r.place === placeLabel(searchData.lat, searchData.lon))
    : null;

  useEffect(() => { saveWeights(weights); }, [weights]);

  useEffect(() => {
    let cancelled = false;
    getWeightPresets()
      .then(list => {
        if (!cancelled && Array.isArray(list) && list.length > 0) setPresets(list);
      })
      .catch(() => { /* лишаємо запасний стандартний профіль */ });
    return () => { cancelled = true; };
  }, []);

  const previewLayer = useCallback(key => showBaseLayer(mapFrameRef.current, key), []);

  /** Повертає true, якщо ділянку знайдено — режим малювання це використовує,
   *  щоб не стирати намальовані точки після невдалої спроби. */
  const runSearch = async (query, drawn = false) => {
    setLoading(true);
    setError(null);
    try {
      const data = await searchPlot(query);
      setSearchData(data);
      return true;
    } catch (e) {
      if (e.response?.status === 404) {
        setError(drawn
          ? 'Не вдалося обробити намальовану ділянку. Перевірте точки та спробуйте ще раз.'
          : 'Ділянку не знайдено. Спробуйте іншу адресу або кадастровий номер.');
      } else {
        setError('Помилка з\'єднання з сервером. Переконайтесь, що backend запущений.');
      }
      return false;
    } finally {
      setLoading(false);
    }
  };

  const handleFinishDraw = async (drawnQuery) => {
    const ok = await runSearch(drawnQuery, true);
    if (ok) setDrawMode(false);
    return ok;
  };

  const runExample = (example) => {
    setQuery(example);
    runSearch(example);
  };

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true">
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 strokeWidth="2" strokeLinejoin="round">
              <path d="M4 8.5 13 4l7 5.5-4 10.5L5 17z" />
              <circle cx="12" cy="11.5" r="2" fill="currentColor" stroke="none" />
            </svg>
          </span>
          <div className="brand-text">
            <h1>Аналіз земельних ділянок</h1>
            <span className="brand-subtitle">Інтелектуальна система геоаналізу</span>
          </div>
        </div>
        <SearchBar query={query} onQueryChange={setQuery} onSearch={runSearch} loading={loading} />
      </header>

      <main className="app-main">
        {error && <div className="error-banner" role="alert">{error}</div>}

        <div className={searchData ? 'content-grid' : 'content-grid content-grid--empty'}>
          <div className="map-section">
            <MapView
              frameRef={mapFrameRef}
              data={searchData}
              drawMode={drawMode}
              busy={loading}
              onStartDraw={() => { setError(null); setDrawMode(true); }}
              onCancelDraw={() => setDrawMode(false)}
              onFinishDraw={handleFinishDraw}
              onExample={runExample}
            />
          </div>

          {searchData && (
            <aside className="side-panel">
              <PricePanel
                data={searchData}
                latestReport={latestReport}
                onOpen3d={() => setShow3d(true)}
              />
              <PurposePanel weights={weights} onChange={setWeights} presets={presets} />
              <ReportPanel
                searchData={searchData}
                weights={weights}
                presets={presets}
                onPreviewLayer={previewLayer}
                reports={reports}
                onReportsChange={setReports}
              />
            </aside>
          )}
        </div>
      </main>

      {show3d && (
        <Suspense fallback={<div className="threed-overlay"><div className="threed-fallback">Завантажуємо 3D…</div></div>}>
          <ThreeDView
            boundaries={searchData?.boundaries}
            lat={searchData?.lat}
            lon={searchData?.lon}
            elevation={searchData?.elevation ?? null}
            areaM2={searchData?.areaSqM}
            perimeterM={searchData?.perimeterM}
            onClose={() => setShow3d(false)}
          />
        </Suspense>
      )}

      <footer className="app-footer">
        LandPlot Analyzer &copy; {new Date().getFullYear()} &mdash; PhD Research Project
      </footer>
    </div>
  );
}
