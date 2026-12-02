import { createServer } from 'node:http'
import { pathToFileURL } from 'node:url'

export function challengeServer() {
  const members = new Map()

  return createServer(async (request, response) => {
    const json = (status, value) => {
      response.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
      response.end(JSON.stringify(value))
    }
    if (request.url !== '/challenge') return json(404, {})
    const token = /^Bearer ([0-9a-f-]{36})$/.exec(request.headers.authorization ?? '')?.[1]
    const member = token && members.get(token)
    try {
      if (request.method === 'POST') {
        const parts = []
        let size = 0
        for await (const part of request) {
          size += part.length
          if (size > 1024) {
            json(413, {})
            return
          }
          parts.push(part)
        }
        const { alias, minutes, week } = JSON.parse(Buffer.concat(parts).toString('utf8'))
        if (
          typeof alias !== 'string' || !/^[\p{L}\p{N} _-]{1,24}$/u.test(alias) ||
          !Number.isInteger(minutes) || minutes < 0 || minutes > 10080 ||
          typeof week !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(week)
        ) return json(400, {})
        if (!token) return json(401, {})
        if (!member && members.size >= 100) return json(503, {})
        members.set(token, { alias, minutes, week })
        return json(200, {})
      }
      if (!member) return json(401, {})
      if (request.method === 'DELETE') {
        members.delete(token)
        return json(200, {})
      }
      if (request.method === 'GET') {
        const scores = [...members.values()].filter(row => row.week === member.week)
          .map(({ alias, minutes }) => ({ alias, minutes }))
          .sort((a, b) => b.minutes - a.minutes)
        return json(200, { scores })
      }
      return json(405, {})
    } catch {
      return json(400, {})
    }
  })
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  challengeServer().listen(8786, '127.0.0.1', () => {
    console.log('미루 로컬 습관 도전 · 127.0.0.1:8786')
  })
}
