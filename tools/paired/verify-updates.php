<?php

declare(strict_types=1);

use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;

// Included only by the guarded verifier, after the first set of assertions and acceptance checkpoint.
if (!isset($scope, $company, $owner, $records, $dir) || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing updates verification context.');
}
$before = json_decode(file_get_contents($dir.'/before-updates.json'), true, flags: JSON_THROW_ON_ERROR);
$updates = json_decode(file_get_contents($dir.'/updates-result.json'), true, flags: JSON_THROW_ON_ERROR);
$refs = DB::table('assistant_operations')->where($scope)->pluck('operation_ref');
$delivery = DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->where('channel', 'native');
if (array_column($updates, 'action') !== ['quotation.convert', 'customer.edit', 'vendor.edit']
    || $refs->count() !== 13 || (clone $delivery)->count() !== 13
    || $delivery->distinct()->count('operation_ref') !== 13) {
    throw new RuntimeException('Missing or repeated updates.');
}
$history = file($dir.'/record-effects', FILE_IGNORE_NEW_LINES);
if (count($history) !== 34) {
    throw new RuntimeException('Expected the original 31 requests and three historical lookups.');
}
foreach (array_slice($history, 31) as $lookup) {
    $effect = json_decode($lookup, true, flags: JSON_THROW_ON_ERROR);
    if ($effect['request'] !== 'POST status 200' || $effect['enabled'] !== false
        || !$effect['unchanged'] || $effect['added'] !== array_fill(0, 7, 0)) {
        throw new RuntimeException('Historical record lookup changed business state.');
    }
}
$effects = file($dir.'/update-effects', FILE_IGNORE_NEW_LINES);
foreach ($updates as $i => $result) {
    $requests = ['capabilities 200', 'prepare 200', 'revise 200'];
    if ($i === 0) {
        $requests[] = 'revise 200';
    }
    foreach ([...$requests, 'confirm 200', 'status 403', 'status 200'] as $request) {
        $effect = json_decode(array_shift($effects) ?? '', true, flags: JSON_THROW_ON_ERROR);
        $added = ($i === 0 && $request === 'confirm 200') ? [0, 0, 0, 0, 1, 0, 1] : array_fill(0, 7, 0);
        if ($effect['request'] !== 'POST '.$request || !$effect['unchanged'] || $effect['added'] !== $added
            || $effect['enabled'] !== !str_starts_with($request, 'status ')) {
            throw new RuntimeException('Wrong update request or economic effects.');
        }
    }
    $row = DB::table('assistant_operations')->where($scope)->where('operation_ref', $result['operation_ref'])->sole();
    if ($row->action_family !== $result['action'] || $row->state !== 'committed' || (int) $row->revision !== 2
        || $row->channel !== 'native' || (int) $row->actor_id !== (int) $owner->id
        || $row->client_event_id !== $result['client_event_id'] || $row->request_key !== $result['request_key']
        || $row->review_ref !== $result['review_ref'] || $row->payload_digest !== $result['payload_digest']
        || $row->review_digest !== $result['review_digest']) {
        throw new RuntimeException('Unexpected update operation identity.');
    }
    if ($i > 0) {
        $party = DB::table($i === 1 ? 'customers' : 'vendors')->where($scope)
            ->where('public_id', $records[$i - 1]['record']['id'])->sole();
        if ($result['record']['id'] !== $party->public_id || $result['record']['number'] !== $party->code || $party->phone !== '00503'
            || $party->code !== ($i === 1 ? 'C-01' : 'V-01') || $party->default_currency_code !== 'ILS'
            || $party->name_ar !== ($i === 1 ? null : 'ورّاق') || $party->name_en !== ($i === 1 ? 'Rose Books' : null)
            || $party->preferred_locale !== ($i === 1 ? 'en' : 'ar') || $party->status !== 'active') {
            throw new RuntimeException('Unexpected party change.');
        }
    }
}
if ($effects !== []) {
    throw new RuntimeException('Extra updates requests.');
}
$quote = DB::table('quotations')->where($scope)->where('public_id', $records[3]['record']['id'])->sole();
$draft = DB::table('sales_invoices')->where($scope)->where('quotation_id', $quote->id)->sole();
$warehouse = DB::table('warehouses')->where($scope)->where('code', 'WH-SECOND')->sole();
$line = DB::table('sales_invoice_lines')->where($scope)->where('sales_invoice_id', $draft->id)->sole();
$quoted = DB::table('quotation_lines')->where($scope)->where('quotation_id', $quote->id)->sole();
if ($quote->status !== 'converted' || $quote->converted_to_invoice_id !== $draft->id
    || $draft->public_id !== $updates[0]['record']['id'] || $updates[0]['record']['number'] !== null
    || $draft->status !== 'draft' || $draft->invoice_number !== null || $draft->posting_batch_id !== null
    || $draft->warehouse_id !== $warehouse->id || $draft->customer_id !== $quote->customer_id
    || $draft->created_by !== $owner->id || $draft->document_locale !== 'en' || $draft->currency_code !== 'ILS'
    || (new DateTimeImmutable($draft->issue_date))->modify('+30 days')->format('Y-m-d') !== $draft->due_date
    || $quoted->product_id !== $line->product_id || $line->product_unit_id !== $quoted->product_unit_id
    || !BigDecimal::of($line->quantity)->isEqualTo(2) || !BigDecimal::of($line->unit_price)->isEqualTo(25)
    || !BigDecimal::of($draft->grand_total_currency)->isEqualTo(50) || !BigDecimal::of($draft->tax_total_currency)->isZero()) {
    throw new RuntimeException('Quotation conversion mismatch.');
}
checkAssistantReconciliations($company);
echo json_encode($before + ['saved_updates' => count($updates)], JSON_THROW_ON_ERROR);
