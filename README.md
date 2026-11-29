# Photo2Drawing

Android app that turns a photo of a part into a dimensioned technical drawing.

1. Photograph the part lying next to a bank card (or an A4/A5 sheet) on a plain surface.
2. The app finds the card, straightens the photo to true scale and measures the part's outline.
3. It proposes the dimensions; you check them, snap them to round values, add tolerances, a bore, cones.
4. It draws an ISO-style A4 sheet (section view, end view, dimensions, title block).
5. Export as PDF (true-scale print), DXF (for Fusion 360, FreeCAD, Onshape, LibreCAD) or SVG.

For a 3D print, export the **DXF profile** and use *Revolve* around its axis in your CAD program.

This first version handles **turned parts** (shafts, bushings, knobs, spacers). Curved tubes (sweep) and
boxy parts (several views) are next.

## Install

1. On your phone, open **https://github.com/Stohlberg/photo2drawing/releases**.
2. Download `Photo2Drawing.apk` from the newest release and open it.
3. If asked, allow your browser to install apps from unknown sources.

Every build is signed with the same key, so a new version installs over the old one and keeps your parts.

## How the measuring works

- **Reference:** the card's edges are found in every colour channel; a straight line is fitted to each
  side so the rounded corners don't matter. A perspective warp then makes the card exactly
  85.6 × 53.98 mm, which gives a millimetre scale for everything in the same plane.
- **Outline:** the surface colour is estimated from the image border, the part is everything clearly
  different from it, and each edge is placed halfway between part and surface colour.
- **Profile:** the rotation axis is the direction the outline mirrors itself about. The diameter is
  read at every pixel along it and split into cylinders and cones.
- **Height correction:** a part lying on its side shows its outline at axis height, closer to the
  camera than the card. The camera distance is worked out from the card's size and the lens's focal
  length (EXIF), and every size is scaled back accordingly.

Expect about ±0.3–0.5 mm. Check anything that has to fit with calipers.

## Development

Kotlin, Jetpack Compose, OpenCV 4.9. JDK 17, Android SDK 34.

```
gradle testDebugUnitTest      # vision, drawing and screenshot tests
gradle assembleRelease        # signed APK in app/build/outputs/apk/release
gradle testDebugUnitTest -Proborazzi.record=true   # screen images in app/build/outputs/roborazzi
```

Every push builds the APK on GitHub Actions: pushes to `main` publish a release, other branches a
pre-release preview.

Third-party licences: see [`licenses/`](licenses/README.md).
