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
  "https://github.com/shashankchaurasia136/Tellora/releases/download/v2.1.14"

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
      version: "2.1.13",
      file: "Tellora-2.1.13-macOS.zip",
      url: `${release}/Tellora-2.1.13-macOS.zip`,
      bytes: 11102064,
      sha256:
        "fb8233d00ce5307329d2e93e13e3e4d990946ba6fe92eeee9ee206d651d0d233",
    },
    android: {
      version: "2.1.14",
      file: "Tellora-2.1.14-Android.apk",
      url: `${release}/Tellora-2.1.14-Android.apk`,
      bytes: 2714509,
      sha256:
        "e580bedc68f3d41dc0836ac99dc506d1761fce509897ad7e6e64c8d7937c2872",
    },
  } satisfies Record<string, DownloadTarget>,
}

export type Platform = keyof typeof site.downloads
