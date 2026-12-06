import { Marked } from 'marked';

const markdown = new Marked({
  renderer: {
    link({ href, title, tokens }) {
      const text = this.parser.parseInline(tokens);
      const titleAttr = title ? ` title="${title.replace(/"/g, '&quot;')}"` : '';
      const external = /^https?:/i.test(href) ? ' target="_blank" rel="noopener noreferrer"' : '';
      return `<a href="${href}"${titleAttr}${external}>${text}</a>`;
    },
  },
});

/** Only for the bundled guide files: href and title are not escaped beyond quotes. */
export function renderGuide(source: string): string {
  return markdown.parse(source, { async: false }) as string;
}
