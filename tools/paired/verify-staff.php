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
foreach ([
    2 => ['employee_advances', 'advance_number', 'amount', '20.15'],
    3 => ['salary_entries', 'salary_number', 'net_payable', '90.11'],
    4 => ['salary_payments', 'payment_number', 'amount', '40.02'],
] as $index => [$table, $number, $amount, $expected]) {
    $document = DB::table($table)->where($scope)->where('employee_id', $employee->id)->sole();
    $batch = DB::table('posting_batches')->where($scope)->where('id', $document->posting_batch_id)->sole();
    $inverse = DB::table('posting_batches')->where($scope)->where('reversal_of_id', $batch->id)->sole();
    $receipt = $events[$index]['record'];
    $correction = $events[9 - $index]['record'];
    if ($document->status !== 'reversed' || $document->public_id !== $receipt['id'] || $document->{$number} !== $receipt['number']
        || !BigDecimal::of($document->{$amount})->isEqualTo($expected) || $inverse->public_id !== $correction['id']
        || $receipt['number'] !== $correction['number'] || $document->reversal_posting_batch_id !== $inverse->id
        || $batch->reversed_by_batch_id !== $inverse->id) {
        throw new RuntimeException('Incorrect payroll history for '.$table);
    }
}
$standard = ['capabilities 200', 'prepare 200', 'confirm 200', 'status 403', 'status 200'];
$revision = [$standard[0], $standard[1], 'revise 200', ...array_slice($standard, 2)];
foreach ([
    'staff' => [...$standard, ...$standard],
    'payroll' => [...$standard, ...$standard, ...$standard],
    'payroll_reversal' => [...$revision, ...$revision, ...$revision],
    'staff_report' => ['capabilities 200', 'search 200', 'read 200', 'read 200', 'read 200'],
    'statement' => ['capabilities 200', 'read 200', 'read 200'],
] as $profile => $expected) {
    $logs = file($dir.'/'.$profile.'-effects', FILE_IGNORE_NEW_LINES);
    if (count($logs) !== count($expected)) {
        throw new RuntimeException('Unexpected request count for '.$profile);
    }
    foreach ($expected as $index => $request) {
        $effect = json_decode($logs[$index], true, flags: JSON_THROW_ON_ERROR);
        if (!$effect['unchanged'] || $effect['added'] !== array_fill(0, 7, 0) || $effect['request'] !== 'POST '.$request
            || $effect['enabled'] !== !str_starts_with($request, 'status ')) {
            throw new RuntimeException('Unexpected staff effects for '.$profile.' '.$request);
        }
    }
}
checkAssistantReconciliations($company);
echo json_encode(array_replace($before, ['verified_approvals' => 48, 'staff_changes' => 2,
    'payroll_documents' => 3, 'payroll_inverses' => 3, 'staff_pages' => 3, 'trade_pages' => 2]), JSON_THROW_ON_ERROR);
