import { once } from 'node:events'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { challengeServer } from './challenge-local.mjs'

test('join, share scores within a week, and remove membership on leave', async () => {
  const server = challengeServer().listen(0, '127.0.0.1')
  await once(server, 'listening')
  const url = `http://127.0.0.1:${server.address().port}/challenge`
  const call = (method, token, data) => fetch(url, {
    method,
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    body: data ? JSON.stringify(data) : undefined,
  })
  try {
    assert.equal((await call('GET')).status, 401)
    const first = randomUUID()
    const second = randomUUID()
    assert.equal((await call('POST', first, { alias: '미루', minutes: 20, week: '2026-11-23' })).status, 200)
    assert.equal((await call('POST', first, { alias: '미루', minutes: 20, week: '2026-11-23' })).status, 200)
    assert.equal((await call('POST', second, { alias: '친구', minutes: 10, week: '2026-11-23' })).status, 200)
    await call('POST', randomUUID(), { alias: '다른주', minutes: 40, week: '2026-11-30' })
    assert.deepEqual(await (await call('GET', first)).json(), {
      scores: [{ alias: '미루', minutes: 20 }, { alias: '친구', minutes: 10 }],
    })
    assert.equal((await call('DELETE', second)).status, 200)
    assert.equal((await call('GET', second)).status, 401)
    assert.deepEqual(await (await call('GET', first)).json(), { scores: [{ alias: '미루', minutes: 20 }] })
  } finally {
    server.close()
  }
})
