<?php

declare(strict_types=1);

use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;

/** Return only the exact line IDs whose economics were checked before any deletion. */
function verifyPurchaseDraft(array $scope, string $invoice, string $publicId, array $reviewed): array
{
    $vendor = DB::table('vendors')->where($scope)->where('name_en', 'Paper')->sole();
    $draft = DB::table('purchases')->where($scope)->where('vendor_invoice_number', $invoice)->sole();
    $lines = DB::table('purchase_lines')->where('purchase_id', $draft->id)->orderBy('id')->get();
    if ($draft->vendor_id !== $vendor->id || $draft->public_id !== $publicId || $draft->posting_batch_id !== null
        || $draft->purchase_number !== null || $draft->status !== 'draft' || $draft->currency_code !== 'ILS'
        || !BigDecimal::of($draft->grand_total_currency)->isEqualTo('3.06') || $lines->count() !== 2
        || !BigDecimal::of($lines[0]->quantity)->isEqualTo(3) || !BigDecimal::of($lines[0]->unit_cost)->isEqualTo('1.02')
        || !BigDecimal::of($lines[1]->quantity)->isEqualTo(1) || !BigDecimal::of($lines[1]->unit_cost)->isZero()
        || $lines[0]->stock_movement_id !== null || $lines[1]->stock_movement_id !== null) {
        throw new RuntimeException('Unexpected purchase draft or stock effects.');
    }
    $receiving = DB::table('warehouses')->where($scope)->where('id', $draft->warehouse_id)->sole();
    if ($receiving->public_id !== $reviewed['warehouse'] || $receiving->is_transit || !$receiving->active
        || !array_is_list($reviewed['lines']) || count($reviewed['lines']) !== 2) {
        throw new RuntimeException('Wrong receiving warehouse or selections.');
    }
    foreach (['ST-301', 'ST-302'] as $i => $sku) {
        $product = DB::table('products')->where($scope)->where('sku', $sku)->sole();
        $mapping = DB::table('product_units')->where($scope)->where('product_id', $product->id)
            ->where('is_default_purchase', true)->sole();
        $unit = DB::table('units')->where($scope)->where('id', $mapping->unit_id)->sole();
        if ($product->public_id !== $reviewed['lines'][$i]['product'] || $unit->public_id !== $reviewed['lines'][$i]['unit']
            || $unit->code !== ($i === 0 ? 'test-box' : 'test-notebook') || ($i === 0 && $mapping->is_default_sale)
            || $lines[$i]->product_id !== $product->id || $lines[$i]->product_unit_id !== $mapping->id
            || !$mapping->active || !BigDecimal::of($mapping->conversion_to_base)->isEqualTo($i === 0 ? 10 : 1)
            || !BigDecimal::of($lines[$i]->unit_conversion_ratio)->isEqualTo($i === 0 ? 10 : 1)
            || !BigDecimal::of($lines[$i]->quantity_base)->isEqualTo($i === 0 ? 30 : 1)) {
            throw new RuntimeException('Wrong purchase product, default mapping or base quantity.');
        }
    }
    return $lines->pluck('id')->all();
}
