import { useRef, useState } from 'react';
import { downloadUrl, generateReport } from '../api';
import { placeLabel } from '../format';
import { LAYERS, estimatePages } from '../layers';
import { presetNameById, profileName, totalImportance } from '../weights';
import InfoTooltip from './InfoTooltip';
import LayerCard from './LayerCard';

const AI_PASSWORD_KEY = 'landAnalyzer.aiPassword';
const MAX_REPORTS = 5;

// Пароль AI просимо раз за сесію вкладки: sessionStorage зникає разом із нею.
function loadAiPassword() {
  try {
    return sessionStorage.getItem(AI_PASSWORD_KEY) ?? '';
  } catch {
    return '';
  }
}

function storeAiPassword(value) {
  try {
    if (value) sessionStorage.setItem(AI_PASSWORD_KEY, value);
    else sessionStorage.removeItem(AI_PASSWORD_KEY);
  } catch {
    // Сховище недоступне — пароль просто не запам'ятається.
  }
}

const progressLabel = (p, aiEnabled) => {
  if (p < 20) return 'Збираємо дані про ділянку...';
  if (p < 45) return 'Генеруємо карти шарів...';
  if (p < 75) return aiEnabled ? 'AI аналізує ділянку...' : 'Формуємо PDF...';
  if (p < 100) return 'Завершуємо звіт...';
  return 'Готово!';
};

const formatTime = (date) => date.toLocaleTimeString('uk-UA', { hour: '2-digit', minute: '2-digit' });

export default function ReportPanel({
  searchData, weights, presets, onPreviewLayer, reports, onReportsChange,
}) {
  const [layers, setLayers] = useState(['SCHEME', 'SATELLITE', 'TERRAIN']);
  const [aiEnabled, setAiEnabled] = useState(false);
  const [aiPassword, setAiPassword] = useState(loadAiPassword);
  const [loading, setLoading] = useState(false);
  const [progress, setProgress] = useState(0);
  const [error, setError] = useState(null);
  const passwordRef = useRef(null);

  if (!searchData) return null;

  const weightsValid = totalImportance(weights) > 0;
  const profile = profileName(weights, presets);

  const toggleLayer = (key) => {
    setLayers(prev => (prev.includes(key) ? prev.filter(l => l !== key) : [...prev, key]));
  };

  const changePassword = (value) => {
    setAiPassword(value);
    storeAiPassword(value);
  };

  const handleGenerateClick = () => {
    if (layers.length === 0) {
      setError('Оберіть хоча б один шар карти');
      return;
    }
    if (aiEnabled && !aiPassword.trim()) {
      setError('Введіть пароль доступу до AI');
      passwordRef.current?.focus();
      return;
    }
    setError(null);
    runGenerate();
  };

  const runGenerate = async () => {
    setLoading(true);
    setProgress(0);
    const interval = setInterval(() => {
      setProgress(p => Math.min(92, p + (92 - p) * 0.06 + 0.4));
    }, 400);
    try {
      const result = await generateReport({
        lat: searchData.lat,
        lon: searchData.lon,
        title: `${searchData.lat.toFixed(6)}, ${searchData.lon.toFixed(6)}`,
        areaHa: searchData.areaHa,
        priceUah: searchData.priceUah,
        priceUsd: searchData.priceUsd,
        elevation: searchData.elevation,
        suitability: searchData.suitability,
        geoJson: searchData.geoJson,
        boundaries: searchData.boundaries,
        layers,
        aiEnabled,
        aiPassword: aiEnabled ? aiPassword.trim() : null,
        weights,
      });
      clearInterval(interval);
      setProgress(100);

      const url = URL.createObjectURL(result.blob);
      const filename = `LandReport_${Date.now()}.pdf`;
      downloadUrl(url, filename);

      const report = {
        id: Date.now(),
        url,
        filename,
        time: formatTime(new Date()),
        suitability: result.suitability,
        // Назва з відповіді сервера — та сама, що надрукована в PDF.
        profile: presetNameById(result.profileId, presets) ?? profile,
        pages: result.pages,
        place: placeLabel(searchData.lat, searchData.lon),
      };
      // Звіти сесії живуть в App: щоб порівняти профілі ваг, не шукаючи файли в
      // завантаженнях, а картка результату бачила КП останнього звіту.
      const next = [report, ...reports];
      next.slice(MAX_REPORTS).forEach(r => URL.revokeObjectURL(r.url));
      onReportsChange(next.slice(0, MAX_REPORTS));

      await new Promise(r => setTimeout(r, 400));
    } catch (e) {
      clearInterval(interval);
      // Таймаут раніше показувався як звичайна помилка генерації, і з того
      // повідомлення не було видно, що сервер ще працював, а здався клієнт.
      const timedOut = e.code === 'ECONNABORTED' || e.code === 'ETIMEDOUT';
      if (e.response?.status === 401) {
        setError('Невірний пароль доступу до AI. Введіть його ще раз.');
        changePassword('');
        passwordRef.current?.focus();
      } else if (e.response?.status === 400) {
        setError('Сервер не прийняв ваги чинників. Скиньте їх до стандартних і спробуйте ще раз.');
      } else if (timedOut) {
        setError('Сервер не відповів за відведений час. Спробуйте зменшити кількість шарів або вимкнути AI-аналіз.');
      } else {
        setError('Помилка генерації звіту. Спробуйте ще раз.');
      }
      console.error(e);
    } finally {
      setLoading(false);
      setProgress(0);
    }
  };

  return (
    <div className="report-panel">
      <h3>Генерація PDF-звіту</h3>

      <div className="layer-grid" role="group" aria-label="Шари карти у звіті">
        {LAYERS.map(l => (
          <LayerCard
            key={l.key}
            layer={l}
            lat={searchData.lat}
            lon={searchData.lon}
            checked={layers.includes(l.key)}
            disabled={loading}
            onToggle={() => toggleLayer(l.key)}
            onPreview={() => onPreviewLayer?.(l.mapKey)}
          />
        ))}
      </div>

      <label className="ai-toggle">
        <input
          type="checkbox"
          checked={aiEnabled}
          onChange={e => setAiEnabled(e.target.checked)}
          disabled={loading}
        />
        Висновки Claude AI
        <span className="ai-note">+~60 с</span>
        <InfoTooltip text="Експертний висновок Claude до кожного обраного шару — на сторінці цього шару в PDF. Потрібен пароль доступу." />
      </label>
      {aiEnabled && (
        <input
          ref={passwordRef}
          className="ai-password"
          type="password"
          placeholder="Пароль доступу до AI"
          aria-label="Пароль доступу до AI"
          autoComplete="current-password"
          value={aiPassword}
          onChange={e => changePassword(e.target.value)}
          disabled={loading}
        />
      )}

      <div className="report-summary">
        ≈ {estimatePages(layers.length)} стор. · {profile}{aiEnabled ? ' · з висновками AI' : ''}
      </div>

      {error && <div className="error-msg">{error}</div>}

      <button
        className="generate-btn"
        onClick={handleGenerateClick}
        disabled={loading || !weightsValid}
      >
        {loading ? 'Генерація PDF...' : 'Згенерувати PDF-звіт'}
      </button>

      {loading && (
        <div className="progress-wrap">
          <div className="progress-bar">
            <div className="progress-fill" style={{ width: `${progress}%` }} />
          </div>
          <div className="progress-text">{progressLabel(progress, aiEnabled)}</div>
        </div>
      )}

      {reports.length > 0 && (
        <div className="report-history">
          <div className="report-history-title">Готові звіти</div>
          <ul>
            {reports.map(r => (
              <li key={r.id} className="report-item">
                <div className="report-item-text">
                  <div className="report-item-main">
                    <strong>{r.suitability != null ? `КП ${Math.round(r.suitability * 100)} %` : 'КП —'}</strong>
                    {' · '}{r.profile}
                  </div>
                  <div className="report-item-meta">
                    {[r.time, r.pages ? `${r.pages} стор.` : null, r.place].filter(Boolean).join(' · ')}
                  </div>
                </div>
                <div className="report-item-actions">
                  <button type="button" onClick={() => window.open(r.url, '_blank')}>
                    Відкрити
                  </button>
                  <button
                    type="button"
                    onClick={() => downloadUrl(r.url, r.filename)}
                    aria-label="Завантажити ще раз"
                    title="Завантажити ще раз"
                  >
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                      <path d="M12 3v12M7 10l5 5 5-5M5 21h14" />
                    </svg>
                  </button>
                </div>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  );
}
