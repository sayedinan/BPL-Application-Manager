import type { ReactNode } from 'react';

/** Card with a gray header strip and a darker inset body, like the Dashboard and Logs cards. */
export function Section({
  title,
  aside,
  children,
}: {
  title: string;
  /** Small text at the right end of the header strip. */
  aside?: ReactNode;
  children: ReactNode;
}): JSX.Element {
  return (
    <section className="overflow-hidden rounded-xl border border-rule bg-panel shadow-card dark:shadow-card-dark">
      <div className="flex items-center justify-between gap-3 border-b border-rule px-4 py-3">
        <h3 className="text-sm font-semibold text-ink">{title}</h3>
        {aside && <span className="text-xs text-muted">{aside}</span>}
      </div>
      <div className="bg-panel p-4 transition-theme">{children}</div>
    </section>
  );
}

export function Row({ label, children }: { label: string; children: ReactNode }): JSX.Element {
  return (
    <div className="flex items-start justify-between gap-4 py-1.5 text-sm first:pt-0 last:pb-0">
      <dt className="shrink-0 text-muted">{label}</dt>
      <dd className="min-w-0 break-words text-right font-medium text-ink">{children}</dd>
    </div>
  );
}
