import { useState } from 'react';
import { tileThumb } from '../layers';

/**
 * Плитка шару звіту: мініатюра саме цієї ділянки, назва й короткий підпис.
 * Клік по плитці вмикає шар у звіт; око в кутку — показує шар на карті.
 * Підпис видно завжди, а не в спливній підказці: та відкривалась лише мишею.
 */
export default function LayerCard({ layer, lat, lon, checked, disabled, onToggle, onPreview }) {
  const thumb = tileThumb(layer, lat, lon);
  // Пам'ятаємо, який саме тайл не завантажився: для нової ділянки — нова спроба.
  const [failedSrc, setFailedSrc] = useState(null);
  const position = `${(thumb.fx * 100).toFixed(1)}% ${(thumb.fy * 100).toFixed(1)}%`;

  return (
    <div className={checked ? 'layer-card checked' : 'layer-card'}>
      <label className="layer-card-main" title={layer.info}>
        <input
          type="checkbox"
          className="visually-hidden"
          checked={checked}
          disabled={disabled}
          onChange={onToggle}
        />
        <span className="layer-thumb">
          {failedSrc !== thumb.src && (
            <img
              src={thumb.src}
              alt=""
              loading="lazy"
              style={{ objectPosition: position, filter: layer.thumbFilter }}
              onError={() => setFailedSrc(thumb.src)}
            />
          )}
          <span
            className="layer-thumb-marker"
            style={{ left: `${thumb.fx * 100}%`, top: `${thumb.fy * 100}%` }}
          />
          {checked && <span className="layer-check" aria-hidden="true">✓</span>}
        </span>
        <span className="layer-name">{layer.label}</span>
        <span className="layer-hint">{layer.hint}</span>
      </label>
      <button
        type="button"
        className="layer-preview"
        onClick={onPreview}
        aria-label={`Показати шар «${layer.label}» на карті`}
        title="Показати на карті"
      >
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
             strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M1 12s4-7 11-7 11 7 11 7-4 7-11 7S1 12 1 12z" />
          <circle cx="12" cy="12" r="3" />
        </svg>
      </button>
    </div>
  );
}
