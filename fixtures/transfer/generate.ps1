#requires -Version 7.4
param([Parameter(Mandatory)][string]$Root)
$ErrorActionPreference='Stop'
$null=New-Item -ItemType Directory -Path $Root
$domains='Amber','Cobalt','Jade','Ruby'
$gold=[Collections.Generic.List[object]]::new()
$roles=[Collections.Generic.List[object]]::new()
foreach ($part in 'train','dev','test') {
    $dir=Join-Path $Root $part
    $null=New-Item -ItemType Directory -Path $dir
    $lines=[Collections.Generic.List[string]]::new()
    $lines.Add('package counters; class Ledger {')
    $id=0
    for ($i=0;$i -lt $domains.Count;$i++) {
        $domain=$domains[$i]
        $other=$domains[($i+1)%4]
        $lines.Add("int stock$i; int read${domain}Balance(){ return stock$i; }")
        $lines.Add("int u$i, v$i; int show${domain}Balance(){return u$i;} int current${domain}Balance(){return v$i;}")
        $variants='core','solo','duo','singleShift','doubleShift'
        if ($part -ne 'train') {
            $variants+='renamed','wrapped','misleading','opaque'
            $lines.Add("int x$i, y$i, z$i; int get${domain}Balance(){return x$i;} int fetch${other}Balance(){return y$i;}")
        }
        foreach ($v in $variants) {
            $freq=switch ($v) { core {8} solo {1} duo {2} singleShift {1} doubleShift {2} default {0} }
            $field=switch ($v) { singleShift {"u$i"} doubleShift {"v$i"} renamed {"x$i"} misleading {"y$i"} opaque {"z$i"} default {"stock$i"} }
            $stem=if ($freq) { "$v$domain" } else { "$part$v$i" }
            $up="add$stem"
            $down="use$stem"
            if ($v -eq 'wrapped') {
                $lines.Add("static void $up(Ledger q,Ledger p){addcore$domain(p);} static void $down(Ledger p,Ledger q){usecore$domain(p);}")
                $start="$up(b,a);"
                $finish="$down(a,b);"
                $alternate="$down(c,b);"
            } else {
                $lines.Add("static void $up(Ledger p){p.$field++;} static void $down(Ledger p){p.$field--;}")
                $start="$up(a);"
                $finish="$down(a);"
                $alternate="$down(c);"
            }
            foreach ($name in $up,$down) {
                $role=if ($name -eq $up) { "$domain+" } else { "$domain-" }
                $roles.Add([pscustomobject]@{split=$part;method=$name;role=$role;variant=$v;frequency=$freq})
            }
            if ($part -eq 'train') {
                foreach ($n in 1..$freq) {
                    $lines.Add("void sample$id(Ledger a){ $start $finish }")
                    $id++
                }
                continue
            }
            $cases=[ordered]@{
                straight="$start $finish"
                alias="Ledger c=a; $start $alternate"
                cleanup="$start try { if(flag)return; } finally { $finish }"
                missing="$start"
                reversed="$finish $start"
                branch="$start if(flag){ $finish }"
                different="Ledger c=new Ledger(); $start $alternate"
                uncertain="Ledger c=b; $start $alternate"
            }
            if ($part -eq 'dev') { $cases=[ordered]@{preview="if(!flag)return; $start $finish"} }
            foreach ($kind in $cases.Keys) {
                $caller="$part$id"
                $lines.Add("void $caller(Ledger a, Ledger b, boolean flag){ $($cases[$kind]) }")
                $truth=switch ($kind) {
                    uncertain {'unknown'}
                    {$_ -in 'missing','reversed','branch','different'} {'positive'}
                    default {'negative'}
                }
                $gold.Add([pscustomobject]@{split=$part;caller=$caller;target=$up;frequency=$freq;variant=$v;kind=$kind;truth=$truth})
                $id++
            }
        }
    }
    $lines.Add('}')
    $lines | Set-Content "$dir/Ledger.java" -Encoding utf8NoBOM
}
$gold | Export-Csv "$Root/sites.csv"
$roles | Export-Csv "$Root/roles.csv"
