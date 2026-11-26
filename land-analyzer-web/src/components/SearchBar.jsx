/** Поле пошуку. Текст тримає App: стартовий екран підставляє в нього приклади. */
export default function SearchBar({ query, onQueryChange, onSearch, loading }) {
  const handleSubmit = (e) => {
    e.preventDefault();
    if (query.trim()) onSearch(query.trim());
  };

  return (
    <form className="search-bar" onSubmit={handleSubmit} role="search">
      <span className="search-field">
        <svg className="search-icon" width="16" height="16" viewBox="0 0 24 24" fill="none"
             stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-3.5-3.5" />
        </svg>
        <input
          type="text"
          value={query}
          onChange={e => onQueryChange(e.target.value)}
          placeholder="Адреса, кадастровий номер або координати (lat,lon; lat,lon; …)"
          aria-label="Пошук ділянки"
          disabled={loading}
        />
        {query && !loading && (
          <button
            type="button"
            className="search-clear"
            onClick={() => onQueryChange('')}
            aria-label="Очистити пошук"
            title="Очистити"
          >
            ×
          </button>
        )}
      </span>
      <button type="submit" className="search-submit" disabled={loading || !query.trim()}>
        {loading && <span className="spinner" aria-hidden="true" />}
        {loading ? 'Пошук…' : 'Знайти'}
      </button>
    </form>
  );
}
