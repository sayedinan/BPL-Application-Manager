/* global process, console */
// Rebuilds public/downloads/watchtower-health-endpoint.pdf from src/guides/health.md.
// Run after editing the guide: node scripts/build-health-pdf.mjs [path-to-chrome-or-edge]
// Uses a headless Chromium browser (Edge on Windows by default) to print the page.
import { execFileSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { marked } from 'marked';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const source = readFileSync(join(root, 'src/guides/health.md'), 'utf8')
  // The download links only make sense on the web page.
  .replace(/^\[Download as PDF\].*\n\n/m, '');

const browser =
  process.argv[2] ??
  [
    'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    '/usr/bin/google-chrome',
    '/usr/bin/chromium',
  ].find(existsSync);
if (!browser) throw new Error('No Chrome/Edge found; pass its path as the first argument.');

const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><title>Watchtower: Application Health Endpoint</title>
<style>
  @page { size: A4; margin: 18mm 16mm; }
  body { font: 10.5pt/1.5 "Segoe UI", Arial, sans-serif; color: #1a1f2b; }
  .brand { font-size: 9pt; letter-spacing: .08em; text-transform: uppercase; color: #5a6475; border-bottom: 2px solid #1a1f2b; padding-bottom: 4px; margin-bottom: 14px; }
  h1 { font-size: 20pt; margin: 0 0 10px; }
  h2 { font-size: 14pt; margin: 22px 0 8px; border-bottom: 1px solid #d5d9e0; padding-bottom: 3px; break-after: avoid; }
  h3 { font-size: 11.5pt; margin: 16px 0 6px; break-after: avoid; }
  code { font: 9pt Consolas, "Courier New", monospace; background: #f1f3f6; padding: 0 3px; border-radius: 3px; }
  pre { background: #f1f3f6; border: 1px solid #d5d9e0; border-radius: 4px; padding: 8px 10px; white-space: pre-wrap; }
  pre code { background: none; padding: 0; font-size: 8.5pt; line-height: 1.35; }
  blockquote { margin: 8px 0; padding: 2px 12px; border-left: 4px solid #d5d9e0; color: #4a5263; }
  table { border-collapse: collapse; width: 100%; margin: 8px 0; font-size: 9.5pt; }
  th, td { border: 1px solid #d5d9e0; padding: 4px 7px; text-align: left; vertical-align: top; }
  th { background: #f1f3f6; }
  tr, pre { break-inside: avoid; }
</style></head><body><div class="brand">Watchtower</div>${marked.parse(source)}</body></html>`;

const dir = mkdtempSync(join(tmpdir(), 'health-pdf-'));
const htmlFile = join(dir, 'health.html');
writeFileSync(htmlFile, html);
const out = join(root, 'public/downloads/watchtower-health-endpoint.pdf');
execFileSync(browser, [
  '--headless',
  '--disable-gpu',
  `--user-data-dir=${join(dir, 'profile')}`,
  '--no-pdf-header-footer',
  `--print-to-pdf=${out}`,
  pathToFileURL(htmlFile).href,
]);
console.log(`Wrote ${out}`);
