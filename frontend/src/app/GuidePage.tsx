import { useMemo } from 'react';
import { Link, useParams } from 'react-router-dom';

import { renderGuide } from '@/app/guideMarkdown';

const GUIDE_FILES = import.meta.glob<string>('../guides/*.md', {
  query: '?raw',
  import: 'default',
  eager: true,
});

function guideSource(os: string | undefined): string | null {
  if (os !== 'windows' && os !== 'linux' && os !== 'health') return null;
  return GUIDE_FILES[`../guides/${os}.md`] ?? null;
}

// Prose styling without the typography plugin: arbitrary child selectors on the container.
const PROSE_CLASS = [
  'text-sm leading-relaxed text-ink',
  '[&_h1]:mb-4 [&_h1]:text-2xl [&_h1]:font-semibold',
  '[&_h2]:mb-3 [&_h2]:mt-8 [&_h2]:border-b [&_h2]:border-rule [&_h2]:pb-1 [&_h2]:text-lg [&_h2]:font-semibold',
  '[&_h3]:mb-2 [&_h3]:mt-6 [&_h3]:text-base [&_h3]:font-semibold',
  '[&_p]:my-3 [&_ul]:my-3 [&_ul]:list-disc [&_ul]:pl-6 [&_ol]:my-3 [&_ol]:list-decimal [&_ol]:pl-6 [&_li]:my-1',
  '[&_a]:text-brand-600 [&_a]:underline',
  '[&_blockquote]:my-3 [&_blockquote]:border-l-4 [&_blockquote]:border-rule [&_blockquote]:pl-4 [&_blockquote]:text-muted',
  '[&_code]:rounded [&_code]:bg-sunken [&_code]:px-1 [&_code]:py-0.5 [&_code]:font-mono [&_code]:text-[0.85em]',
  '[&_pre]:my-3 [&_pre]:overflow-x-auto [&_pre]:rounded-lg [&_pre]:border [&_pre]:border-rule [&_pre]:bg-sunken [&_pre]:p-3',
  '[&_pre_code]:bg-transparent [&_pre_code]:p-0',
  '[&_table]:my-4 [&_table]:block [&_table]:max-w-full [&_table]:overflow-x-auto [&_table]:border-collapse',
  '[&_th]:border [&_th]:border-rule [&_th]:bg-sunken [&_th]:px-3 [&_th]:py-1.5 [&_th]:text-left',
  '[&_td]:border [&_td]:border-rule [&_td]:px-3 [&_td]:py-1.5 [&_td]:align-top',
].join(' ');

/** A setup guide (server or health endpoint), rendered from the markdown files bundled in src/guides. */
export function GuidePage(): JSX.Element {
  const { os } = useParams();
  const source = guideSource(os);
  const html = useMemo(() => (source === null ? '' : renderGuide(source)), [source]);

  if (source === null) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-10 text-center">
        <h1 className="text-xl font-semibold text-ink">Guide not found</h1>
        <Link to="/" className="mt-4 inline-block text-sm text-brand-600 underline">
          Back to dashboard
        </Link>
      </div>
    );
  }

  return (
    <article className="mx-auto max-w-3xl px-4 py-8">
      {/* Safe: the markdown is our own file bundled at build time, never user input. */}
      <div className={PROSE_CLASS} dangerouslySetInnerHTML={{ __html: html }} />
    </article>
  );
}
