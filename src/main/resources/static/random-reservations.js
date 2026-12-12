const form = document.querySelector('#reservation-batch');
const results = document.querySelector('#results');
const progress = document.querySelector('#progress');
const rows = document.querySelector('#reservation-results');
const submit = form.querySelector('button');
const ports = [form.dataset.portOne, form.dataset.portTwo];
const maxLong = 9223372036854775807n;

function randomBetween(min, max) {
    const count = max - min + 1n;
    const space = 1n << 64n;
    const cutoff = space - space % count;
    const sample = new BigUint64Array(1);
    do {
        crypto.getRandomValues(sample);
    } while (sample[0] >= cutoff);
    return min + sample[0] % count;
}

async function sendReservation(port, campaignId, amount) {
    const reservationId = `random-${crypto.randomUUID()}`;
    const endpoint = new URL('/api/reservations', window.location.origin);
    endpoint.port = port;
    // Write an integer JSON token directly so amounts above Number.MAX_SAFE_INTEGER retain their precision.
    const body = `{"reservation_id":${JSON.stringify(reservationId)},"campaign_id":${JSON.stringify(campaignId)},"amount_cents":${amount}}`;
    let outcome = 'failed';
    let detail;
    try {
        const response = await fetch(endpoint, {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body,
            signal: AbortSignal.timeout(20000)
        });
        const record = await response.json();
        if (response.ok) {
            outcome = record.outcome;
        }
        detail = record.decline_reason || record.code || record.state || 'Unexpected response';
        detail = `${response.status} · ${detail}`;
    } catch {
        detail = 'No readable response · outcome unknown';
    }
    return {reservationId, campaignId, amount, port, outcome, detail};
}

form.addEventListener('input', () => {
    for (const input of form.querySelectorAll('input')) {
        input.setCustomValidity('');
    }
});

form.addEventListener('submit', async event => {
    event.preventDefault();
    if (submit.disabled) {
        return;
    }
    const {startSuffix, endSuffix, minAmount, maxAmount, limit} = form.elements;
    const start = BigInt(startSuffix.value);
    const end = BigInt(endSuffix.value);
    const min = BigInt(minAmount.value);
    const max = BigInt(maxAmount.value);
    for (const [field, valid, message] of [
        [startSuffix, start <= maxLong, 'Use a suffix of at most 9223372036854775807.'],
        [endSuffix, end >= start && end <= maxLong, 'Use an ending suffix at least as large as the start and at most 9223372036854775807.'],
        [minAmount, min > 0n && min <= maxLong, 'Use a positive amount of at most 9223372036854775807 cents.'],
        [maxAmount, max >= min && max <= maxLong, 'Use a maximum at least as large as the minimum and at most 9223372036854775807 cents.']
    ]) {
        field.setCustomValidity(valid ? '' : message);
    }
    if (!form.reportValidity()) {
        return;
    }

    const count = Number(randomBetween(1n, BigInt(limit.valueAsNumber)));
    const firstBackend = Number(randomBetween(0n, 1n));
    const totals = {approved: 0, declined: 0, failed: 0};
    submit.disabled = true;
    results.hidden = false;
    rows.replaceChildren();
    progress.textContent = `Submitting ${count} requests…`;
    try {
        for (let offset = 0; offset < count; offset += ports.length) {
            const pairSize = Math.min(ports.length, count - offset);
            const pair = Array.from({length: pairSize}, (_, index) => {
                const port = ports[(firstBackend + offset + index) % ports.length];
                const campaignId = `camp-${randomBetween(start, end)}`;
                return sendReservation(port, campaignId, randomBetween(min, max));
            });
            const completed = await Promise.all(pair);
            for (const result of completed) {
                totals[result.outcome]++;
                const row = rows.insertRow();
                for (const field of [result.reservationId, result.campaignId, result.amount, result.port, result.detail]) {
                    row.insertCell().textContent = String(field);
                }
            }
            progress.textContent = `${offset + completed.length} of ${count} completed · ${totals.approved} approved · ${totals.declined} declined · ${totals.failed} failed`;
        }
    } finally {
        submit.disabled = false;
    }
});
