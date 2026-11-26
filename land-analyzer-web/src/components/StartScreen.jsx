/**
 * Стартовий екран до першого пошуку: як шукати, приклади, що запускаються
 * одним кліком, малювання ділянки і що дасть аналіз.
 */

const Icon = ({ children, size = 18 }) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor"
       strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    {children}
  </svg>
);

const PIN = (
  <>
    <path d="M12 21s-7-7.6-7-12a7 7 0 1 1 14 0c0 4.4-7 12-7 12z" />
    <circle cx="12" cy="9" r="2.5" />
  </>
);

// Приклади мають справді знаходитись: кадастровий номер є в локальній базі
// (cadastre_data.json), координати — та сама ділянка ~1 га під Львовом, на
// якій перевірено рельєф і 3D.
const EXAMPLES = [
  {
    kind: 'Адреса',
    query: 'вул. Хрещатик 1, Київ',
    icon: PIN,
  },
  {
    kind: 'Кадастровий номер',
    query: '4610136900:01:001:0001',
    icon: <path d="M5 9h14M5 15h14M10 4 8 20M16 4l-2 16" />,
  },
  {
    kind: 'Координати меж',
    query: '49.7750,24.0548; 49.7750,24.0562; 49.7741,24.0562; 49.7741,24.0548',
    icon: (
      <>
        <path d="M12 3.5 20 9.3 17 18.5H7L4 9.3z" />
        <circle cx="12" cy="3.5" r="1.4" fill="currentColor" />
        <circle cx="20" cy="9.3" r="1.4" fill="currentColor" />
        <circle cx="17" cy="18.5" r="1.4" fill="currentColor" />
        <circle cx="7" cy="18.5" r="1.4" fill="currentColor" />
        <circle cx="4" cy="9.3" r="1.4" fill="currentColor" />
      </>
    ),
  },
];

const FEATURES = [
  {
    title: 'Межі й рельєф',
    text: 'Площа, периметр і 3D-модель з висотами',
    icon: <path d="m3 19 6-10 4 6 2.5-3.5L21 19z" />,
  },
  {
    title: 'Оцінка вартості',
    text: 'Нормативна й ринкова ціна в гривнях і доларах',
    icon: (
      <>
        <rect x="3" y="6" width="18" height="12" rx="2" />
        <circle cx="12" cy="12" r="2.5" />
        <path d="M6.5 9.5h.01M17.5 14.5h.01" />
      </>
    ),
  },
  {
    title: 'Придатність',
    text: 'Шість чинників, ваги під призначення ділянки',
    icon: (
      <>
        <path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1" />
        <circle cx="15" cy="6" r="2" />
        <circle cx="9" cy="12" r="2" />
        <circle cx="17" cy="18" r="2" />
      </>
    ),
  },
  {
    title: 'PDF-звіт',
    text: 'Карти шарів, клімат і висновки Claude AI',
    icon: (
      <>
        <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z" />
        <path d="M14 3v5h5M9 13h6M9 17h4" />
      </>
    ),
  },
];

export default function StartScreen({ busy, onExample, onStartDraw }) {
  return (
    <div className="start-screen">
      <section className="start-card" aria-labelledby="start-title">
        <span className="start-mark" aria-hidden="true">
          <Icon size={24}>{PIN}</Icon>
        </span>
        <h2 id="start-title">Знайдіть земельну ділянку</h2>
        <p className="start-lead">
          Введіть адресу, кадастровий номер або координати меж у поле пошуку
          вгорі. Система покаже межі на карті, оцінить вартість і складе PDF-звіт
          про придатність ділянки.
        </p>

        <div className="start-label">Спробуйте приклад</div>
        <div className="start-examples">
          {EXAMPLES.map(ex => (
            <button
              key={ex.kind}
              type="button"
              className="start-example"
              onClick={() => onExample(ex.query)}
              disabled={busy}
              title={`Знайти: ${ex.query}`}
            >
              <span className="start-example-icon"><Icon>{ex.icon}</Icon></span>
              <span className="start-example-text">
                <span className="start-example-kind">{ex.kind}</span>
                <span className="start-example-query">{ex.query}</span>
              </span>
              <span className="start-example-go"><Icon size={16}><path d="m9 6 6 6-6 6" /></Icon></span>
            </button>
          ))}
        </div>

        <div className="start-divider"><span>або</span></div>

        <button type="button" className="start-draw" onClick={onStartDraw} disabled={busy}>
          <Icon size={17}>
            <path d="M12 20h9" />
            <path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z" />
          </Icon>
          Намалювати ділянку на карті
        </button>
      </section>

      <ul className="start-features" aria-label="Що дає аналіз">
        {FEATURES.map(f => (
          <li key={f.title} className="start-feature">
            <span className="start-feature-icon"><Icon>{f.icon}</Icon></span>
            <span>
              <strong>{f.title}</strong>
              <span className="start-feature-text">{f.text}</span>
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}
