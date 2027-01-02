<?php
declare(strict_types=1);
use App\Models\{Product,ProductUnit,ProductBarcode,Warehouse,Unit};
use Illuminate\Support\Facades\DB;
use Brick\Math\BigDecimal;
function ensureCase(bool $ok, string $reason): void {
    if (!$ok) throw new RuntimeException($reason);
}
ensureCase(isset($company,$scope,$dir,$owner) && getenv('PAIRED_OWNED_SLOT') === '3342' && is_file($dir.'/assistant-proof.json'), 'Guard');
[$kind,$type,$stage] = explode('-', $argv[2]);
ensureCase(in_array($kind,['sku','barcode'],true) && in_array($type,['fresh','saved'],true) && in_array($stage,['start','end'],true),'Step');
auth()->setUser($owner);
$case = "$kind-$type";
$saved = $type === 'saved';
$products = [];
foreach (['ST-301','ST-302','ST-303'] as $key) {
    $products[] = Product::where($scope)->where('active',true)->where('public_id',$data['products'][$key])->sole();
}
[$a,$b,$c] = $products;
$economic = static function (): string {
    $rows = postingEvidenceSnapshot();
    foreach (['customer_payments','customer_payment_allocations','inventory_balances','inventory_cost_states','money_accounts',
        'document_sequences','assistant_message_outbox','expenses','money_transfers','vendor_payments','purchases','purchase_lines'] as $table)
        $rows[$table] = DB::table($table)->orderBy('id')->get()->all();
    return hash('sha256',serialize($rows));
};
$invoices = static function (): array {
    $rows = [];
    foreach (DB::table('sales_invoices')->orderBy('id')->get() as $invoice) {
        $lines = DB::table('sales_invoice_lines')->where('sales_invoice_id',$invoice->id)->orderBy('id')->get()->all();
        $rows[$invoice->id] = hash('sha256',serialize([$invoice,$lines]));
    }
    return $rows;
};
$baseline = "$dir/$case.baseline";
if ($stage === 'start') {
    if ($case === 'sku-fresh') {
        $b->update(['sku'=>'ST-502','name_en'=>'ST-302']);
        ProductUnit::create($scope + ['product_id'=>$c->id,'unit_id'=>$b->base_unit_id,'is_base'=>false,
            'is_default_sale'=>false,'is_default_purchase'=>false,'conversion_to_base'=>'1']);
        $c->update(['sku'=>'ST-302']);
    } elseif ($case === 'barcode-fresh') {
        $c->update(['sku'=>'ST-303']);
        ProductBarcode::create($scope + ['product_id'=>$c->id,'barcode'=>'ST-302','type'=>'code128']);
    }
    ensureCase($b->sku==='ST-502' && $b->name_en==='ST-302' && $c->sku===($kind==='sku'?'ST-302':'ST-303')
        && ProductBarcode::where($scope)->where('barcode','ST-302')->where('product_id',$c->id)->count()===($kind==='sku'?0:1)
        && ProductUnit::where($scope)->where('product_id',$c->id)->where('unit_id',$b->base_unit_id)->count()===1, 'Collision setup');
    file_put_contents($baseline,json_encode([$economic(),$invoices(),DB::table('assistant_operations')->where($scope)->count()],JSON_THROW_ON_ERROR));
    $units = array_map(fn($p)=>Unit::where($scope)->whereKey($p->base_unit_id)->sole()->public_id,[$a,$b]);
    echo json_encode(['warehouse'=>Warehouse::where($scope)->where('is_default',true)->sole()->public_id,'units'=>$units],JSON_THROW_ON_ERROR);
    return;
}
[$digest,$old,$count] = json_decode(file_get_contents($baseline),true,flags:JSON_THROW_ON_ERROR);
ensureCase(hash_equals($digest,$economic()),'Unexpected economic effect');
$now = $invoices();
ensureCase(!array_diff_assoc($old,$now) && count($now)===count($old)+(int)$saved,'Unexpected invoice change');
if ($saved) {
    $id = array_key_first(array_diff_key($now,$old));
    $invoice = DB::table('sales_invoices')->where($scope)->where('id',$id)->sole();
    ensureCase($invoice->invoice_number===null && $invoice->posting_batch_id===null && $invoice->status==='draft'
        && BigDecimal::of($invoice->grand_total_currency)->isEqualTo(136),'Saved source');
    $lines = DB::table('sales_invoice_lines')->where($scope)->where('sales_invoice_id',$id)->orderBy('id')->get();
    ensureCase($lines->count()===2,'Line count');
    foreach ([$a,$b] as $i=>$p) {
        $line = $lines[$i];
        $unit = ProductUnit::where($scope)->whereKey($line->product_unit_id)->sole();
        ensureCase($line->product_id===$p->id && $unit->product_id===$p->id && $unit->unit_id===$p->base_unit_id
            && BigDecimal::of($line->quantity)->isEqualTo([4,3][$i]) && BigDecimal::of($line->unit_price)->isEqualTo([25,12][$i]),'Stored identity');
    }
}
$r=json_decode(file_get_contents("$dir/$case-end.request"),true,flags:JSON_THROW_ON_ERROR);
$ops=DB::table('assistant_operations')->where($scope);
$row=(clone $ops)->where('operation_ref',$r['operation_ref'])->sole();
ensureCase($row->actor_id===$owner->id && $row->state==='awaiting_confirmation' && $row->sealed_review!==null
    && $row->request_key===null && $row->action_family===($saved?'sale.edit':'sale.draft')
    && $row->review_ref===$r['review_ref'] && $row->revision===$r['revision'] && $row->revision===($saved?3:4)
    && $row->review_digest===$r['review_digest'],'Prior review changed');
ensureCase(($saved ? (clone $ops)->where('operation_ref',$r['source'])->sole()->state==='committed' : $r['source']===$row->operation_ref),'Source');
$retry=DB::table('assistant_operation_requests')->where($scope)->where('request_key',$r['replay'])->sole();
ensureCase($retry->operation_ref===$row->operation_ref && $retry->revision===$row->revision-1,'Replay');
$checks=file("$dir/refusals",FILE_IGNORE_NEW_LINES);
ensureCase(count($checks)===($saved?4:3) && array_unique($checks)===['unchanged'],'Refusal evidence');
unlink("$dir/refusals");
checkAssistantReconciliations($company);
echo json_encode(['case'=>$case,'refusals'=>count($checks),'review_unchanged'=>true,'exact_retry'=>true,
    'stored_drafts'=>(int)$saved,'unintended_postings'=>0,'healthy_reconciliations'=>6],JSON_THROW_ON_ERROR);
