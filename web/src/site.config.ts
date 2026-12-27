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
  "https://github.com/shashankchaurasia136/Tellora/releases/download/v2.1.15"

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
      version: "2.1.15",
      file: "Tellora-2.1.15-macOS.zip",
      url: `${release}/Tellora-2.1.15-macOS.zip`,
      bytes: 11159228,
      sha256:
        "0c94101818fe0721c35342cefd0b77dc503ea4d5d7e366e19b25bc8f0177c161",
    },
    android: {
      version: "2.1.15",
      file: "Tellora-2.1.15-Android.apk",
      url: `${release}/Tellora-2.1.15-Android.apk`,
      bytes: 2730893,
      sha256:
        "358205b8528d6654a57ce2320ee71e35c84fbf2fce00e3500c9fb8bfa8da2889",
    },
  } satisfies Record<string, DownloadTarget>,
}

export type Platform = keyof typeof site.downloads
