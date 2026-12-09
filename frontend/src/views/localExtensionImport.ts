import type { createExtensionsClient, PackagePreview } from '../native/extensions.ts';

type ImportClient = Pick<ReturnType<typeof createExtensionsClient>['packages'], 'prepare' | 'cancel'>;

export async function prepareLocalExtension(client: ImportClient, signal: AbortSignal, review: (preview: PackagePreview) => void) {
  if (signal.aborted) return;
  // The native picker has no cancellation API. Release a ticket received after navigation.
  const preview = await client.prepare();
  if (!preview) return;
  if (signal.aborted) await client.cancel(preview.ticket);
  else review(preview);
}
