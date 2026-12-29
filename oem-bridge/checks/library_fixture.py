"""Loopback-only test data for DriveChecks. Never use a real account.

Requires ffmpeg. On a disposable emulator, forward tcp:18763 with adb reverse,
open the app and use 127.0.0.1:18763 over HTTP with dummy input in both fields.
Run instrumentation with -e fixture local-library. No data is sent upstream.
"""
import json
import re
import subprocess
import tempfile
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit


def guid(i):
    return str(uuid.UUID(int=i + 1000))


user = dict(guid=guid(99), userGUID=guid(99), username='drive', name='Drive',
            nickname='Drive', isAdmin=True, role='admin', id=1,
            userToken=str(uuid.uuid4()), avatar='', isEnabled=True)
tracks = []
for i, name in enumerate(['暮色公路', '海岸线', '沿海日记', '潮汐', '北岸来信', '山海之间',
                          '余晖', '风的去向', '晚霞', '灯塔', '渡口', '夜行列车', '启程', '雾中的桥', '清晨', '海风']):
    artist = dict(name=['旅人', '北岸乐队', '贺川', '南风'][i % 4], guid=guid(20 + i % 4))
    album = dict(name=['沿海日记', '天际线', '归途', '夏日航线'][i % 4], guid=guid(30 + i % 4), coverId=guid(i))
    tracks.append(dict(guid=guid(i), trackGUID=guid(i), title=name, artists=[artist],
                       album=album, artist=artist['name'], albumName=album['name'], duration=180000,
                       coverId=guid(i), isFavorite=False, hasLyric=i < 2, path=f'/fixture/{i}.mp3',
                       audioSpec=dict(format='mp3', duration=180000, size=2880044, bitRate=128000,
                                      sampleRate=44100, channel=2, channels=2, codec='mp3', bitDepth=16)))
playlists = [dict(name=name, guid=guid(40+i), playlistGUID=guid(40+i), coverId=guid(i),
                  trackCount=16, count=16, description='本地测试歌单', user=user, creator=user, isFavorite=False)
             for i, name in enumerate(['沿海自驾', '落日时分榜', '通勤路上', '周末出发'])]


def response(path, query):
    if path.endswith('/lyric/list'):
        track = parse_qs(query).get('trackGUID', [''])[0]
        if track not in (guid(0), guid(1)):
            return dict(list=[])
        marker = 'A' if track == guid(0) else 'B'
        text = '\n'.join(f'[00:{s:02d}.00]测试字幕 {marker}{s:02d}' for s in range(0, 60, 2))
        return dict(preferred=guid(81), list=[dict(guid=guid(81), trackGUID=track, content=text, offset=0)])
    if path.endswith('/playlist/detail'):
        return next((row for row in playlists if row['guid'] in query), playlists[0])
    if path.endswith('/track/transcode'):
        url = '/music/api/v1/track/fn22index.m3u8'
        return dict(url=url, path=url, streamUrl=url, sessionId=guid(75), status='ready',
                    id=guid(75), guid=guid(75), transcode=False, needTranscode=False, format='mp3')
    if path.endswith(('/track/metadata', '/track/audio-info')):
        return tracks[0]
    if any(s in path for s in ('/list', '/search/', 'batch-detail')):
        rows = []
        if '/playlist/' in path or '/search/playlist' in path:
            rows = playlists
        elif any(s in path for s in ('/track/', '/search/track', '/play-history/', '/favorite-track/')):
            rows = tracks
        if '/play-history/' in path:
            rows = [tracks[0], tracks[1], tracks[0], *tracks[2:10], tracks[1], *tracks[10:]]
        q = parse_qs(query).get('q', [''])[0].lower()
        if '/search/track' in path and q != 'drive':
            rows = [t for t in tracks if q in (t['title']+t['artist']+t['albumName']).lower()]
        return dict(list=rows, total=len(rows), totalCount=len(rows), page=1, size=50)
    return dict(user, initializationComplete=True, initialized=True, isInitialized=True, state=1,
                user=user, userInfo=user, token=user['userToken'], version='1.1.3', serverVersion='1.1.3',
                appVersion='1.1.3', list=[], total=0, serverName='Drive', deviceId=guid(88),
                deviceName='Drive', serverId=guid(87), serverGUID=guid(87), libraryCount=1, trackCount=16)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        self.close_connection = True
        self.do_GET()

    def do_GET(self):
        url = urlsplit(self.path)
        name = url.path.split('/')[-1]
        if '/static/cover' in url.path:
            payload = (Path(__file__).resolve().parents[1] / 'assets/road.png').read_bytes()
            mime = 'image/png'
        elif name in ('stream', 'fn22index.m3u8'):
            payload = (self.server.media / 'fn22index.m3u8').read_bytes()
            mime = 'application/vnd.apple.mpegurl'
        elif re.fullmatch(r'fn22seg[0-9]{2}\.ts', name):
            segment = self.server.media / name
            if not segment.exists():
                self.send_error(404)
                return
            payload, mime = segment.read_bytes(), 'video/mp2t'
        else:
            data = response(url.path, url.query)
            payload = json.dumps(dict(code=0, msg='success', message='success', data=data)).encode()
            mime = 'application/json'
        self.send_response(200)
        self.send_header('Content-Type', mime)
        self.send_header('Content-Length', str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as tmp, ThreadingHTTPServer(('127.0.0.1', 18763), Handler) as server:
        server.media = Path(tmp)
        subprocess.run(['ffmpeg', '-loglevel', 'error', '-f', 'lavfi', '-i', 'sine=frequency=440:duration=180',
                        '-filter:a', 'volume=0.01', '-ac', '2', '-c:a', 'aac', '-b:a', '128k', '-f', 'hls',
                        '-hls_list_size', '0', '-hls_time', '10', '-hls_segment_filename', 'fn22seg%02d.ts',
                        'fn22index.m3u8'], cwd=tmp, check=True)
        server.serve_forever()
