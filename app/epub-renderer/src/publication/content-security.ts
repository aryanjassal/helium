/** Permit generated stylesheet blobs without relaxing script execution policy. */
export function allowBlobStylesheets(html: string): string {
  return html.replace(/<meta\b[^>]*>/giu, tag => {
    if (!/http-equiv\s*=\s*(["'])Content-Security-Policy\1/iu.test(tag)) return tag;
    return tag.replace(
      /content\s*=\s*(["'])([\s\S]*?)\1/iu,
      (_match, quote: string, policy: string) =>
        `content=${quote}${allowBlobInStylePolicy(policy)}${quote}`,
    );
  });
}

function allowBlobInStylePolicy(policy: string): string {
  const directives = policy.split(';').map(value => value.trim()).filter(Boolean);
  let styleSources: string[] | null = null;
  let hasStyleElementDirective = false;
  const updated = directives.map(directive => {
    const tokens = directive.split(/\s+/u);
    const name = tokens[0]?.toLowerCase();
    if (name !== 'style-src' && name !== 'style-src-elem') return directive;
    if (name === 'style-src') styleSources = tokens.slice(1).filter(source => source !== "'none'");
    if (name === 'style-src-elem') hasStyleElementDirective = true;
    const sources = tokens.slice(1).filter(source => source !== "'none'");
    if (!sources.includes("'unsafe-inline'")) sources.push("'unsafe-inline'");
    if (!sources.includes('blob:')) sources.push('blob:');
    return `${name} ${sources.join(' ')}`;
  });
  if (!styleSources) {
    updated.push("style-src 'self' 'unsafe-inline' blob:");
    styleSources = ["'self'", "'unsafe-inline'", 'blob:'];
  }
  if (!hasStyleElementDirective) {
    const sources = styleSources as string[];
    if (!sources.includes("'unsafe-inline'")) sources.push("'unsafe-inline'");
    updated.push(`style-src-elem ${sources.includes('blob:') ? sources.join(' ') : `${sources.join(' ')} blob:`}`);
  }
  return `${updated.join('; ')};`;
}
