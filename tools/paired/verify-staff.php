<?php

declare(strict_types=1);

use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;

if (!isset($scope, $owner, $company, $dir) || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing isolated staff context.');
}
$before = json_decode(file_get_contents($dir.'/before-staff.json'), true, flags: JSON_THROW_ON_ERROR);
$events = json_decode(file_get_contents($dir.'/staff-result.json'), true, flags: JSON_THROW_ON_ERROR);
$refs = DB::table('assistant_operations')->where($scope)->pluck('operation_ref');
$delivery = DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->where('channel', 'native');
if ($before['verified_approvals'] !== 40 || $refs->count() !== 48 || (clone $delivery)->count() !== 48
    || $delivery->distinct()->count('operation_ref') !== 48 || array_column($events, 'action') !== [
        'employee.create', 'employee.edit', 'employee.advance', 'salary.entry', 'salary.payment',
        'salary.payment.reverse', 'salary.entry.reverse', 'employee.advance.reverse',
    ]) {
    throw new RuntimeException('Wrong payroll sequence or repeated confirmation.');
}
foreach ($events as $index => $event) {
    $op = DB::table('assistant_operations')->where($scope)->where('operation_ref', $event['operation_ref'])->sole();
    if ($op->state !== 'committed' || $op->channel !== 'native' || $op->actor_id !== $owner->id
        || (int) $op->revision !== ($index >= 5 ? 2 : 1) || $op->action_family !== $event['action']
        || $op->client_event_id !== $event['client_event_id'] || $op->request_key !== $event['request_key']
        || $op->review_ref !== $event['review_ref'] || $op->payload_digest !== $event['payload_digest']
        || $op->review_digest !== $event['review_digest']) {
        throw new RuntimeException('Wrong payroll approval or event.');
    }
}
$employee = DB::table('employees')->where($scope)->where('code', '00427')->sole();
if ($employee->public_id !== $events[0]['record']['id'] || $employee->name !== 'نور مثال' || $employee->phone !== null
    || $events[0]['record'] !== $events[1]['record']) {
    throw new RuntimeException('Employee edit mismatch.');
}
$expectedRows = ['employees' => [$employee->id]];
$baseline = $before['staff_baseline'];
unset($before['staff_baseline']);
$documents = [];
foreach ([
    2 => ['employee_advances', 'advance_number', 'amount', '20.15'],
    3 => ['salary_entries', 'salary_number', 'net_payable', '90.11'],
    4 => ['salary_payments', 'payment_number', 'amount', '40.02'],
] as $index => [$table, $number, $amount, $expected]) {
    $document = DB::table($table)->where($scope)->where('employee_id', $employee->id)->sole();
    $batch = DB::table('posting_batches')->where($scope)->where('id', $document->posting_batch_id)->sole();
    $inverse = DB::table('posting_batches')->where($scope)->where('reversal_of_id', $batch->id)->sole();
    $documents[$index] = $document;
    $expectedRows[$table] = [$document->id];
    foreach ([$batch, $inverse] as $journal) {
        $expectedRows['posting_batches'][] = $journal->id;
        $lines = DB::table('posting_lines')->where($scope)->where('posting_batch_id', $journal->id)->get();
        $sides = $index === 3 ? [['100.12'], ['10.01', '90.11']] : [[$expected], [$expected]];
        if ($journal->id === $inverse->id) {
            $sides = array_reverse($sides);
        }
        foreach ($sides as $side => $amounts) {
            [$column, $other] = $side === 0 ? ['debit_base', 'credit_base'] : ['credit_base', 'debit_base'];
            foreach ($amounts as $value) {
                $line = $lines->sole(static fn ($row) => BigDecimal::of($row->{$column})->isEqualTo($value)
                    && BigDecimal::of($row->{$other})->isZero());
                $expectedRows['posting_lines'][] = $line->id;
            }
        }
    }
    $receipt = $events[$index]['record'];
    $correction = $events[9 - $index]['record'];
    if ($document->status !== 'reversed' || $document->public_id !== $receipt['id'] || $document->{$number} !== $receipt['number']
        || !BigDecimal::of($document->{$amount})->isEqualTo($expected) || $inverse->public_id !== $correction['id']
        || $receipt['number'] !== $correction['number'] || $document->reversal_posting_batch_id !== $inverse->id
        || $batch->reversed_by_batch_id !== $inverse->id) {
        throw new RuntimeException('Incorrect payroll history for '.$table);
    }
}
foreach (['salary_advance_allocations' => ['employee_advance_id', 2, '10.01'],
    'salary_payment_allocations' => ['salary_payment_id', 4, '40.02']] as $table => [$key, $index, $amount]) {
    $allocation = DB::table($table)->where($scope)->where('salary_entry_id', $documents[3]->id)->sole();
    if ($allocation->{$key} !== $documents[$index]->id || $allocation->status !== 'reversed'
        || !BigDecimal::of($allocation->allocated_amount)->isEqualTo($amount)) {
        throw new RuntimeException('Incorrect payroll allocation release.');
    }
    $expectedRows[$table] = [$allocation->id];
}
$after = staffSnapshot();
foreach ($expectedRows as $table => $ids) {
    $old = $baseline[$table] ?? [];
    $added = array_keys(array_diff_key($after[$table], $old));
    sort($added, SORT_NUMERIC);
    sort($ids, SORT_NUMERIC);
    if ($added !== $ids || array_diff_assoc($old, $after[$table])) {
        throw new RuntimeException('Unrelated writes in '.$table);
    }
}
$expectedSequences = ['employee_advance' => 2, 'salary_entry' => 3, 'salary_payment' => 4];
$previous = $baseline['document_sequences'] ?? [];
foreach ($after['document_sequences'] as $id => $sequence) {
    $old = $previous[$id] ?? null;
    unset($previous[$id]);
    if ($old === $sequence) {
        continue;
    }
    $type = $sequence['document_type'];
    $next = $old['next_number'] ?? 1;
    $number = $sequence['prefix'].'-'.($sequence['year'] > 0 ? $sequence['year'].'-' : '')
        .str_pad((string) $next, $sequence['padding'], '0', STR_PAD_LEFT);
    if (!isset($expectedSequences[$type]) || $sequence['company_id'] !== $company->id
        || $sequence['next_number'] !== $next + 1 || $events[$expectedSequences[$type]]['record']['number'] !== $number
        || ($old && array_diff_assoc($old, $sequence, ['updated_at' => $old['updated_at'], 'next_number' => $next]))) {
        throw new RuntimeException('Unexpected document number change.');
    }
    unset($expectedSequences[$type]);
}
if ($previous || $expectedSequences) {
    throw new RuntimeException('Missing payroll sequence.');
}
$sharing = getenv('PAIRED_ASSISTANT_SHARING') !== false;
if ($sharing) {
    $outcomes = DB::table('assistant_statement_reviews')->where('company_id', $company->id)
        ->where('actor_id', $owner->id)->orderBy('id')->pluck('state')->all();
    if ($outcomes !== ['not_simulated', 'simulated'] || DB::table('assistant_statement_simulations')->count() !== 1
        || DB::table('assistant_message_outbox')->count() !== 0) {
        throw new RuntimeException('Unexpected statement simulation effects.');
    }
    $before['sharing_recovered'] = $outcomes;
}
$aliases = isset($data['aliases']);
if ($aliases) {
    if (DB::table('assistant_customer_aliases')->count() !== 0) {
        throw new RuntimeException('Unexpected retained shortcut.');
    }
    $before['shortcut_removed'] = true;
}
$standard = ['capabilities 200', 'prepare 200', 'confirm 200', 'status 403', 'status 200'];
$revision = [$standard[0], $standard[1], 'revise 200', ...array_slice($standard, 2)];
foreach ([
    'staff' => [...$standard, ...$standard],
    'payroll' => [...$standard, ...$standard, ...$standard],
    'payroll_reversal' => [...$revision, ...$revision, ...$revision],
    'staff_report' => ['capabilities 200', 'search 200', 'read 200', 'read 200', 'read 200'],
    'statement' => ['capabilities 200', 'read 200', 'read 200', ...($sharing ? ['read 200', 'read 200'] : []),
        ...($aliases ? ['capabilities 200', 'read 200', 'read 200'] : [])],
    ...($aliases ? ['alias' => ['remember 409', 'remember 200', 'lookup 200', 'lookup 200', 'lookup 200', 'forget 200', 'lookup 200']] : []),
    ...($sharing ? ['sharing' => ['capabilities 200', 'review 200', 'status 200', 'approve 200',
        'capabilities 200', 'review 200', 'approve 200', 'status 200']] : []),
] as $profile => $expected) {
    $logs = file($dir.'/'.$profile.'-effects', FILE_IGNORE_NEW_LINES);
    if (count($logs) !== count($expected)) {
        throw new RuntimeException('Unexpected request count for '.$profile);
    }
    foreach ($expected as $index => $request) {
        $effect = json_decode($logs[$index], true, flags: JSON_THROW_ON_ERROR);
        if (!$effect['unchanged'] || $effect['added'] !== array_fill(0, 7, 0) || $effect['request'] !== 'POST '.$request
            || $effect['enabled'] !== ($profile === 'sharing' || !str_starts_with($request, 'status '))) {
            throw new RuntimeException('Unexpected staff effects for '.$profile.' '.$request);
        }
    }
}
if (isset($data['returns'])) {
    $before['checkpoint'] = postingEvidenceSnapshot();
}
checkAssistantReconciliations($company);
echo json_encode(array_replace($before, ['verified_approvals' => 48, 'staff_changes' => 2,
    'payroll_documents' => 3, 'payroll_inverses' => 3, 'staff_pages' => 3, 'trade_pages' => 2]), JSON_THROW_ON_ERROR);
