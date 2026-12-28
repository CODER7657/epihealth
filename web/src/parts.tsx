import type { Advice, Severity, Source } from "./api";
import { hasSource } from "./checks";

export const HAZARD_NAMES: Record<string, string> = {
  heat: "Heat",
  air: "Air pollution",
  uv: "Strong sun",
  mosquito: "Mosquito disease",
};
export const hazardName = (hazard: string) => (Object.hasOwn(HAZARD_NAMES, hazard) ? HAZARD_NAMES[hazard] : hazard);
const SEVERITY_NAMES: Record<Severity, string> = { danger: "Danger", caution: "Take care" };

export const localTime = (text: string) =>
  new Date(text).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

export function SourceLink({ source }: { source: Source }) {
  return /^https?:\/\//i.test(source.url) ? (
    <a href={source.url} target="_blank" rel="noopener noreferrer">
      {source.name}
    </a>
  ) : (
    <span>{source.name}</span>
  );
}

type CardProps = { title: string; hazard: string; severity: Severity; detail?: string; advice?: Advice };

export function WarningCard({ title, hazard, severity, detail, advice }: CardProps) {
  return (
    <article className={`warning ${severity}`}>
      <p className="tag">
        <strong>{SEVERITY_NAMES[severity]}</strong> {hazardName(hazard)}
      </p>
      <h3>{title}</h3>
      {detail && <p className="detail">{detail}</p>}
      {hasSource(advice) ? (
        <>
          {advice.intro && <p>{advice.intro}</p>}
          <ul>
            {advice.items.map((item) => (
              <li key={item}>{item}</li>
            ))}
          </ul>
          <p className="source">
            Advice from <SourceLink source={advice.source} />
            {advice.source.checked_on && `, checked ${advice.source.checked_on}`}
          </p>
        </>
      ) : (
        <p className="source">No advice is shown, because its official source is missing.</p>
      )}
    </article>
  );
}
