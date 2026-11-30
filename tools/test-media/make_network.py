#!/usr/bin/env python3
"""Test data for Video's Network and Streams tabs on the emulator. Test use only.

    python3 tools/test-media/make_network.py          # after make_videos.swift

Writes:
  test-media/out-nas/Video/Concerts/...   copies of two clips + an .srt beside one (serve it with
                                          webdav_server.py --root test-media/out-nas --port 8085)
  test-media/out-streams/tv.m3u           a channel list pointing at http://10.0.2.2:8086/... clips,
                                          plus guide.xml (XMLTV) for now/next
Serve the streams folder with:  python3 -m http.server 8086 --bind 127.0.0.1 -d test-media/out-streams
The emulator reaches both servers through 10.0.2.2.
"""
import datetime as dt
import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / "test-media"
SRC = ROOT / "out"

SRT = """1
00:00:01,000 --> 00:00:04,000
The tide was early that night,

2
00:00:04,500 --> 00:00:08,000
so we played until the lamps went out.

3
00:00:09,000 --> 00:00:13,000
Subtitles from the NAS, beside the video.
"""


def main():
    nas = ROOT / "out-nas" / "Video" / "Concerts"
    nas.mkdir(parents=True, exist_ok=True)
    shutil.copy(SRC / "Movies" / "Harbour Lights Live at the Pier.mp4", nas / "Harbour Lights Live at the Pier.mp4")
    (nas / "Harbour Lights Live at the Pier.en.srt").write_text(SRT, encoding="utf-8")
    shutil.copy(SRC / "Download" / "Monsoon Static official video.mp4", nas / "Monsoon Static Bandung 2023.mp4")
    (ROOT / "out-nas" / "Video" / "Small venues").mkdir(parents=True, exist_ok=True)

    st = ROOT / "out-streams"
    st.mkdir(parents=True, exist_ok=True)
    shutil.copy(SRC / "Movies" / "Diving at Menjangan.mp4", st / "laut-biru.mp4")
    shutil.copy(SRC / "Download" / "Monsoon Static official video.mp4", st / "irama.mp4")
    shutil.copy(SRC / "DCIM" / "Camera" / "VID_20261128_171500.mp4", st / "kota-news.mp4")
    base = "http://10.0.2.2:8086"
    (st / "tv.m3u").write_text(
        f'#EXTM3U url-tvg="{base}/guide.xml"\n'
        f'#EXTINF:-1 tvg-id="k24" tvg-logo="{base}/none.png" group-title="News",Kota News 24\n{base}/kota-news.mp4\n'
        f'#EXTINF:-1 tvg-id="lbt" group-title="Documentary",Laut Biru TV\n{base}/laut-biru.mp4\n'
        f'#EXTINF:-1 tvg-id="irm" group-title="Music",Irama Music\n#EXTVLCOPT:http-user-agent=VideoTest/1.0\n{base}/irama.mp4\n',
        encoding="utf-8",
    )
    now = dt.datetime.now(dt.timezone.utc).replace(minute=0, second=0, microsecond=0)
    def t(h):
        return (now + dt.timedelta(hours=h)).strftime("%Y%m%d%H%M%S +0000")
    progs = "".join(
        f'<programme start="{t(h)}" stop="{t(h + 1)}" channel="{c}"><title>{name} {h + 1}</title></programme>\n'
        for c, name in [("k24", "Evening news"), ("lbt", "Reef nights"), ("irm", "Top 20 countdown")]
        for h in range(0, 3)
    )
    (st / "guide.xml").write_text(
        '<?xml version="1.0" encoding="UTF-8"?>\n<tv>\n'
        '<channel id="k24"><display-name>Kota News 24</display-name></channel>\n'
        '<channel id="lbt"><display-name>Laut Biru TV</display-name></channel>\n'
        '<channel id="irm"><display-name>Irama Music</display-name></channel>\n'
        + progs + "</tv>\n",
        encoding="utf-8",
    )
    print("wrote", nas, "and", st)


if __name__ == "__main__":
    main()
