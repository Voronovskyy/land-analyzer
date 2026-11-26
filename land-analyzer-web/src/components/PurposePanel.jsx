import { useEffect, useState } from 'react';
import { getWeightPresets } from '../api';
import {
  FACTORS, MAX_IMPORTANCE, STANDARD_WEIGHTS, totalImportance, sameWeights, pickFactors, sharePercent,
} from '../weights';
import InfoTooltip from './InfoTooltip';

const FALLBACK_PRESETS = [{ id: 'STANDARD', name: 'Стандартний', importance: STANDARD_WEIGHTS }];

/**
 * Розподіл ваги між чинниками: тонка сегментована смужка (8 px, зазор 2 px)
 * у фіксованому порядку чинників. Чинник із вагою 0 не малюється. Назва й
 * частка кожної частини — у підказці при наведенні та фокусі, а також у
 * легенді під смужкою, тож підказка нічого не приховує.
 */
function WeightsBar({ weights }) {
  const [active, setActive] = useState(null);
  const total = totalImportance(weights);

  let start = 0;
  const parts = FACTORS.filter(f => weights[f.key] > 0).map(f => {
    const share = weights[f.key] / total;
    const part = { ...f, share, center: start + share / 2 };
    start += share;
    return part;
  });
  const tip = parts.find(p => p.key === active);
  const summary = 'Розподіл ваги: '
    + FACTORS.map(f => `${f.short} ${sharePercent(weights, f.key)} %`).join(', ');

  return (
    <div className="weights-bar-wrap">
      <div className="weights-bar" role="group" aria-label={summary}>
        {parts.map(p => (
          <span
            key={p.key}
            className="weights-bar-hit"
            style={{ flex: `${p.share} 1 0` }}
            tabIndex={0}
            aria-label={`${p.label}: ${sharePercent(weights, p.key)} %`}
            onMouseEnter={() => setActive(p.key)}
            onMouseLeave={() => setActive(null)}
            onFocus={() => setActive(p.key)}
            onBlur={() => setActive(null)}
          >
            <span className="weights-bar-part" style={{ background: p.color }} />
          </span>
        ))}
      </div>
      {tip && (
        <span
          className="weights-bar-tip"
          style={{ left: `clamp(56px, ${tip.center * 100}%, calc(100% - 56px))` }}
          aria-hidden="true"
        >
          <strong>{sharePercent(weights, tip.key)} %</strong>
          <span className="weights-bar-tip-key" style={{ background: tip.color }} />
          {tip.label}
        </span>
      )}
    </div>
  );
}

/**
 * Призначення ділянки: профіль ваг чинників КП одним кліком, розподіл ваги
 * на смужці й ручне налаштування повзунками. Окрема картка, а не рядок у
 * панелі звіту: згорнутий блок там легко було не помітити.
 */
export default function PurposePanel({ weights, onChange }) {
  const [presets, setPresets] = useState(FALLBACK_PRESETS);
  const [manual, setManual] = useState(false);

  useEffect(() => {
    let cancelled = false;
    getWeightPresets()
      .then(list => {
        if (!cancelled && Array.isArray(list) && list.length > 0) setPresets(list);
      })
      .catch(() => { /* лишаємо запасний стандартний профіль */ });
    return () => { cancelled = true; };
  }, []);

  const current = presets.find(p => sameWeights(p.importance, weights));
  const standard = presets.find(p => p.id === 'STANDARD')?.importance ?? STANDARD_WEIGHTS;
  const total = totalImportance(weights);

  return (
    <div className="purpose-panel">
      <div className="purpose-header">
        <h3>Призначення ділянки</h3>
        {!current && <span className="purpose-custom">Власні ваги</span>}
      </div>
      <p className="purpose-hint">Для чого оцінюємо придатність?</p>

      <div className="purpose-options" role="group" aria-label="Профіль ваг чинників">
        {presets.map(p => {
          const selected = current?.id === p.id;
          return (
            <button
              key={p.id}
              type="button"
              className={selected ? 'purpose-option active' : 'purpose-option'}
              aria-pressed={selected}
              onClick={() => onChange(pickFactors(p.importance))}
            >
              {p.name}
            </button>
          );
        })}
      </div>

      {total > 0 ? (
        <>
          <WeightsBar weights={weights} />
          <ul className="weights-legend">
            {FACTORS.map(f => {
              const percent = sharePercent(weights, f.key);
              return (
                <li key={f.key} className={percent === 0 ? 'zero' : undefined}>
                  <span className="weights-legend-swatch" style={{ background: f.color }} />
                  {f.short}
                  <span className="weights-legend-value">{percent} %</span>
                </li>
              );
            })}
          </ul>
        </>
      ) : (
        <div className="error-msg">Хоча б один чинник має бути важливішим за нуль</div>
      )}

      <button
        type="button"
        className="weights-manual-toggle"
        onClick={() => setManual(m => !m)}
        aria-expanded={manual}
      >
        {manual ? 'Сховати ручне налаштування' : 'Налаштувати ваги вручну'}
        <span aria-hidden="true">{manual ? ' ▴' : ' ›'}</span>
      </button>

      {manual && (
        <div className="weights-body">
          {FACTORS.map(f => (
            <div key={f.key} className="weight-row">
              <span className="weight-label">{f.label}</span>
              <input
                type="range"
                min={0}
                max={MAX_IMPORTANCE}
                step={1}
                value={weights[f.key]}
                onChange={e => onChange({ ...weights, [f.key]: Number(e.target.value) })}
                aria-label={`Важливість: ${f.label}`}
              />
              <span className="weight-value">{weights[f.key]}</span>
              <span className="weight-percent">{sharePercent(weights, f.key)} %</span>
              <InfoTooltip text={f.info} />
            </div>
          ))}
          <button
            type="button"
            className="weights-reset"
            onClick={() => onChange(pickFactors(standard))}
            disabled={sameWeights(weights, standard)}
          >
            Скинути до стандартних
          </button>
        </div>
      )}
    </div>
  );
}
