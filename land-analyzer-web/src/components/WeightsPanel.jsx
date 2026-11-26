import { useEffect, useState } from 'react';
import { getWeightPresets } from '../api';
import {
  FACTORS, MAX_IMPORTANCE, STANDARD_WEIGHTS, totalImportance, sameWeights, pickFactors,
} from '../weights';
import InfoTooltip from './InfoTooltip';

const FALLBACK_PRESETS = [{ id: 'STANDARD', name: 'Стандартний', importance: STANDARD_WEIGHTS }];

/**
 * Важливість чинників за шкалою 0–10, а не відсотки: тримати суму рівно 100 %
 * вручну незручно. Відсоток кожного чинника рахується з суми й показується
 * поруч; так само ваги нормалізує сервер.
 */
export default function WeightsPanel({ weights, onChange, disabled }) {
  const [presets, setPresets] = useState(FALLBACK_PRESETS);
  const [open, setOpen] = useState(false);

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

  const choosePreset = (id) => {
    const preset = presets.find(p => p.id === id);
    if (preset) onChange(pickFactors(preset.importance));
  };

  return (
    <div className="weights-panel">
      <button
        type="button"
        className="weights-toggle"
        onClick={() => setOpen(o => !o)}
        aria-expanded={open}
      >
        <span className="weights-caret">{open ? '▾' : '▸'}</span>
        Ваги чинників
        <span className="weights-current">{current ? current.name : 'Власні'}</span>
      </button>

      {open && (
        <div className="weights-body">
          <label className="weights-profile">
            Профіль
            <select
              value={current ? current.id : 'CUSTOM'}
              onChange={e => choosePreset(e.target.value)}
              disabled={disabled}
            >
              {presets.map(p => <option key={p.id} value={p.id}>{p.name}</option>)}
              {!current && <option value="CUSTOM">Власні</option>}
            </select>
          </label>

          {FACTORS.map(f => {
            const value = weights[f.key];
            const percent = total > 0 ? Math.round((value / total) * 100) : 0;
            return (
              <div key={f.key} className="weight-row">
                <span className="weight-label">{f.label}</span>
                <input
                  type="range"
                  min={0}
                  max={MAX_IMPORTANCE}
                  step={1}
                  value={value}
                  onChange={e => onChange({ ...weights, [f.key]: Number(e.target.value) })}
                  disabled={disabled}
                  aria-label={`Важливість: ${f.label}`}
                />
                <span className="weight-value">{value}</span>
                <span className="weight-percent">{percent} %</span>
                <InfoTooltip text={f.info} />
              </div>
            );
          })}

          {total === 0 && (
            <div className="error-msg">Хоча б один чинник має бути важливішим за нуль</div>
          )}

          <button
            type="button"
            className="weights-reset"
            onClick={() => onChange(pickFactors(standard))}
            disabled={disabled || sameWeights(weights, standard)}
          >
            Скинути до стандартних
          </button>
        </div>
      )}
    </div>
  );
}
