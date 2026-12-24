/**
 * Everything that changes with a release lives here.
 *
 * Downloads link to the GitHub release (`url`). Without a `url`, files are read
 * from `public/downloads/` (run `npm run downloads` to
 * copy them from `../dist`). To host one elsewhere, set its `url`. A download
 * with neither a file nor a `url` is shown as unavailable, never as a dead link.
 */
export type DownloadTarget = {
  version: string
  file: string
  url?: string
  /** For a file hosted at `url`: its size in bytes and SHA-256, shown on the page. */
  bytes?: number
  sha256?: string
}

const release =
  "https://github.com/shashankchaurasia136/Tellora/releases/download/v2.1.13"

export const site = {
  name: "Tellora",
  tagline: "Your phone, on your Mac. No cloud. No internet needed.",
  github: "https://github.com/shashankchaurasia136/Tellora",
  /** Shown on the author card near the end of the page. */
  author: {
    name: "Shashank Chaurasia",
    github: "https://github.com/shashankchaurasia136",
  },
  downloads: {
    mac: {
      version: "2.1.11",
      file: "Tellora-2.1.11-macOS.zip",
      url: `${release}/Tellora-2.1.11-macOS.zip`,
      bytes: 11094756,
      sha256:
        "621a910774455e82acfeabc7aa06e574aa7239fdde911b56cc56edfc9825db55",
    },
    android: {
      version: "2.1.13",
      file: "Tellora-2.1.13-Android.apk",
      url: `${release}/Tellora-2.1.13-Android.apk`,
      bytes: 2714509,
      sha256:
        "b269bd91aa8268e03b32123df644f2946b8c34836c0fe13ad832a31ea26cbe25",
    },
  } satisfies Record<string, DownloadTarget>,
}

export type Platform = keyof typeof site.downloads
