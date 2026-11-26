import { useState } from 'react';

export default function InfoTooltip({ text }) {
  const [visible, setVisible] = useState(false);
  return (
    <span className="info-tooltip-wrap">
      <span
        className="info-icon"
        onMouseEnter={() => setVisible(true)}
        onMouseLeave={() => setVisible(false)}
      >
        i
      </span>
      {visible && <span className="info-tooltip">{text}</span>}
    </span>
  );
}
