import type { MetadataRoute } from 'next';

export default function manifest(): MetadataRoute.Manifest {
  return {
    name: 'Expense Tracker · Smart UPI & Card Analytics',
    short_name: 'Expense Tracker',
    description: 'Automatic UPI & bank expense tracking with smart categorization',
    start_url: '/',
    display: 'standalone',
    background_color: '#f6f8fb',
    theme_color: '#12c48b',
    orientation: 'portrait',
    icons: [
      {
        src: '/icon-192.png',
        sizes: '192x192',
        type: 'image/png',
        purpose: 'any',
      },
      {
        src: '/icon-512.png',
        sizes: '512x512',
        type: 'image/png',
        purpose: 'maskable',
      },
    ],
  };
}
