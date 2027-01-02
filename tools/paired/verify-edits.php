<?php

declare(strict_types=1);

use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;

if (!isset($scope, $company, $owner, $records, $dir) || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing edit verification context.');
}
$before = json_decode(file_get_contents($dir.'/before-edits.json'), true, flags: JSON_THROW_ON_ERROR);
$edits = json_decode(file_get_contents($dir.'/edits-result.json'), true, flags: JSON_THROW_ON_ERROR);
$refs = DB::table('assistant_operations')->where($scope)->pluck('operation_ref');
$delivery = DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->where('channel', 'native');
if (($before['saved_updates'] ?? null) !== 3 || $refs->count() !== 20 || (clone $delivery)->count() !== 20
    || $delivery->distinct()->count('operation_ref') !== 20 || array_column($edits, 'action') !== [
        'product.edit', 'sale.draft', 'sale.edit', 'sale.edit', 'quotation.draft', 'quotation.edit', 'quotation.edit',
    ]) {
    throw new RuntimeException('Missing or repeated edits.');
}
$logs = [];
foreach (['record', 'draft', 'catalog'] as $profile) {
    $logs[$profile] = file($dir.'/'.$profile.'-effects', FILE_IGNORE_NEW_LINES);
}
$logs['record'] = array_slice($logs['record'], 34);
foreach ($edits as $i => $result) {
    $create = in_array($i, [1, 4], true);
    $profile = $create ? 'record' : ($i === 0 ? 'catalog' : 'draft');
    $row = DB::table('assistant_operations')->where($scope)->where('operation_ref', $result['operation_ref'])->sole();
    if ($row->action_family !== $result['action'] || $row->state !== 'committed' || (int) $row->revision !== ($create ? 1 : 2)
        || $row->channel !== 'native' || (int) $row->actor_id !== (int) $owner->id
        || $row->client_event_id !== $result['client_event_id'] || $row->request_key !== $result['request_key']
        || $row->review_ref !== $result['review_ref'] || $row->payload_digest !== $result['payload_digest']
        || $row->review_digest !== $result['review_digest'] || ($profile === 'draft' &&
            ($row->draft_source_ref !== $edits[$i - 1]['operation_ref'] || $result['record'] !== $edits[$i - 1]['record']))) {
        throw new RuntimeException('Invalid saved edit or draft lineage.');
    }
    $requests = ['capabilities 200'];
    if ($profile === 'draft') {
        $requests[] = 'open 200';
    }
    $requests[] = 'prepare 200';
    if (!$create) {
        $requests[] = 'revise 200';
    }
    $requests = [...$requests, 'confirm 200', 'status 403', 'status 200'];
    if ($create) {
        $requests[] = 'status 200';
    }
    if (in_array($i, [3, 6], true)) {
        $requests[] = 'open 409';
    }
    foreach ($requests as $request) {
        $effect = json_decode(array_shift($logs[$profile]) ?? '', true, flags: JSON_THROW_ON_ERROR);
        $added = array_fill(0, 7, 0);
        if ($request === 'confirm 200' && $create) {
            $added[$i === 1 ? 4 : 3] = $added[$i === 1 ? 6 : 5] = 1;
        }
        if ($effect['request'] !== 'POST '.$request || !$effect['unchanged'] || $effect['added'] !== $added
            || $effect['enabled'] !== !str_starts_with($request, 'status ')) {
            throw new RuntimeException('Invalid edit effects.');
        }
    }
    if (!$create) {
        continue;
    }
    $sale = $i === 1;
    $document = DB::table($sale ? 'sales_invoices' : 'quotations')->where($scope)
        ->where('public_id', $result['record']['id'])->sole();
    $line = DB::table($sale ? 'sales_invoice_lines' : 'quotation_lines')->where($scope)
        ->where($sale ? 'sales_invoice_id' : 'quotation_id', $document->id)->sole();
    if ($document->status !== 'draft' || $document->currency_code !== 'ILS' || $document->created_by !== $owner->id
        || ($sale && ($document->invoice_number !== null || $document->posting_batch_id !== null || $document->quotation_id !== null))
        || (!$sale && ($document->quotation_number !== $result['record']['number'] || $document->converted_to_invoice_id !== null))
        || !BigDecimal::of($line->quantity)->isEqualTo(2) || !BigDecimal::of($line->unit_price)->isEqualTo(25)
        || !BigDecimal::of($document->grand_total_currency)->isEqualTo(50) || !BigDecimal::of($document->tax_total_currency)->isZero()) {
        throw new RuntimeException('Restored draft mismatch.');
    }
}
$product = DB::table('products')->where($scope)->where('public_id', $records[2]['record']['id'])->sole();
if (array_filter($logs) || $records[2]['record'] !== $edits[0]['record'] || $product->sku !== 'BOOK-01'
    || $product->name_en !== 'Exercise book' || $product->name_ar !== null || $product->default_purchase_cost_base !== null
    || !BigDecimal::of($product->default_sale_price_base)->isEqualTo('4.25')) {
    throw new RuntimeException('Extra requests or incorrect catalog update.');
}
checkAssistantReconciliations($company);
echo json_encode($before + ['saved_catalog' => 1, 'new_draft_sources' => 2, 'saved_draft_edits' => 4], JSON_THROW_ON_ERROR);
