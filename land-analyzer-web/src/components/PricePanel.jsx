import { formatNumber, parseMoney } from '../format';

/**
 * «Результат аналізу»: ключові числа ділянки плитками, КП з останнього звіту
 * для цієї ділянки і 3D-модель як вторинна дія картки.
 */
export default function PricePanel({ data, latestReport, onOpen3d }) {
  if (!data) return null;

  const hectares = data.areaSqM / 10000;
  const uah = parseMoney(data.priceUah);
  const usd = parseMoney(data.priceUsd);
  const hasScore = latestReport?.suitability != null;

  return (
    <div className="result-panel">
      <h3>Результат аналізу</h3>
      <div className="result-coords">
        <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
             strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M12 21s-7-7.6-7-12a7 7 0 1 1 14 0c0 4.4-7 12-7 12z" />
          <circle cx="12" cy="9" r="2.5" />
        </svg>
        {data.lat.toFixed(6)}, {data.lon.toFixed(6)}
      </div>

      <div className="stat-grid">
        <div className="stat-tile">
          <span className="stat-label">Площа</span>
          <span className="stat-value">{formatNumber(hectares, 4)} га</span>
          <span className="stat-sub">{formatNumber(data.areaSqM, 0)} м²</span>
        </div>
        <div className="stat-tile">
          <span className="stat-label">Висота</span>
          {/* null — сервіс висот не відповів; число тут було б вигаданим. */}
          <span className="stat-value">
            {data.elevation != null ? `${formatNumber(data.elevation, 1)} м` : 'немає даних'}
          </span>
          <span className="stat-sub">над рівнем моря</span>
        </div>
        <div className="stat-tile stat-tile--wide">
          <span className="stat-label">Оціночна вартість</span>
          <span className="stat-value">{uah != null ? `${formatNumber(uah, 0)} ₴` : data.priceUah}</span>
          <span className="stat-sub">
            {usd != null ? `≈ $${formatNumber(usd, 0)}` : data.priceUsd}
            {Number.isFinite(data.rate) && ` · курс ${formatNumber(data.rate, 2)} ₴/$`}
          </span>
        </div>
      </div>

      <div className={hasScore ? 'result-score has-score' : 'result-score'}>
        {hasScore ? (
          <>
            <strong>КП {Math.round(latestReport.suitability * 100)} %</strong>
            <span>{latestReport.profile}</span>
            <span className="result-score-meta">зі звіту о {latestReport.time}</span>
          </>
        ) : (
          'Коефіцієнт придатності з’явиться тут після першого звіту'
        )}
      </div>

      <button type="button" className="threed-btn" onClick={onOpen3d}>
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
             strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M12 2 3 7v10l9 5 9-5V7z" />
          <path d="m3 7 9 5 9-5M12 12v10" />
        </svg>
        3D-модель ділянки
      </button>
    </div>
  );
}
