# Story and still of the app

`story.src.html` draws the 20 s vertical story (1080 x 1920) around the app's real
page, on a clock of its own, so every frame comes out the same each time.

    python3 build.py                     # index.html; open it to watch (space pauses, r restarts)
    python3 audio.py                     # a.wav (needs numpy)
    mkdir -p fr && node shoot.js 0 600   # the frames (needs Playwright)
    ffmpeg -framerate 30 -i fr/%04d.jpg -i a.wav -vf format=yuv420p -c:v libx264 -crf 18 -c:a aac -t 20 story.mp4
    node still.js                        # placa.png

`pts.json` holds the big Joya's LEDs: `node points.js > pts.json`
(after `npm install` in `server/`).
Fonts: Archivo Black, Albert Sans and Roboto (SIL Open Font License).
