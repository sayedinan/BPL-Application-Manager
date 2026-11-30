// Application detail URLs use the application name, not the numeric id.
// Names can contain spaces and punctuation, so the name is encoded in the path
// (the server also rejects / \ ? # % and "." / ".."). The DB enforces uniqueness
// on LOWER(name) (V2 migration). Lowercasing both sides here mirrors that rule
// exactly, so at most one application can match.

export const appPath = (name: string): string => `/apps/${encodeURIComponent(name)}`;

export const findAppByName = <T extends { name: string }>(
  apps: T[],
  nameParam: string | undefined,
): T | undefined => {
  if (!nameParam) return undefined;
  const wanted = nameParam.toLowerCase();
  return apps.find((a) => a.name.toLowerCase() === wanted);
};