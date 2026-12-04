package app.dotledger.data

import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.selection.SelectionBoundary
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.roundToInt

/** Read the bank's physical columns instead of depending on PDF object/column reading order. */
@RequiresApi(35)
internal object BankPdfExtractor {
    private val dates=Regex("\\b\\d{1,2}[-/][A-Za-z]{3}[-/]\\d{2,4}\\b")
    private val furniture=Regex("(?i)^(e-statement|page\\b|total\\b|generated\\b|this statement\\b)")
    data class Table(val header:List<String>,val records:List<List<String>>)

    fun extract(page:PdfRenderer.Page,raw:String,account:app.dotledger.model.Account):Table? {
        val bkash=account==app.dotledger.model.Account.BKASH
        fun search(text:String):List<RectF> {
            fun exact(value:String)=page.searchText(value).flatMap { it.bounds }.filter{it.width()>0&&it.height()>0}
            val direct=exact(text)
            if(direct.isNotEmpty()||!text.contains(' '))return direct
            // Some generators omit spaces between separate header text runs in the text layer.
            val parts=text.split(Regex("\\s+"));val hits=parts.map{exact(it)}
            return hits.first().mapNotNull { first ->
                val union=RectF(first);var previous=first
                for(next in hits.drop(1)) {
                    val match=next.filter{it.left>=previous.right-1f && it.left-previous.right<maxOf(it.height(),previous.height())*4f && abs(it.centerY()-previous.centerY())<maxOf(it.height(),previous.height())}
                        .minByOrNull{it.left}?:return@mapNotNull null
                    union.union(match);previous=match
                }
                union
            }
        }
        val dateHeaders=(if(bkash) search("Date & Time") else search("TRN. DATE")+search("TRN.DATE")+search("TRN DATE")).sortedBy{it.top}
        val names=if(bkash)listOf("Transaction Type","Transaction Details","Out","In","Charge/Fee","Balance")
            else listOf("DESCRIPTION","REFERENCE","DEBITS","CREDITS","BALANCE")
        val candidates=names.map { search(it) }
        var header:List<RectF>?=null
        for(d in dateHeaders) {
            val rest=candidates.map { list -> list.filter{abs(it.centerY()-d.centerY())<maxOf(d.height(),it.height())}.minByOrNull{it.left} }
            if(rest.any{it==null})continue
            val hs=listOf(d)+rest.filterNotNull()
            if(hs.zipWithNext().all{(a,b)->a.centerX()<b.centerX()}){header=hs;break}
        }
        val h=header?:return null
        val edges=if(bkash)listOf(0f,h[1].left-3f,h[2].left-3f,h[3].left-h[0].height()*2f,
            (h[3].right+h[4].left)/2,(h[4].right+h[5].left)/2,(h[5].right+h[6].left)/2,page.width.toFloat())
            else listOf(0f,(h[0].right+h[1].left)/2,h[2].left-4f,
                (h[2].right+h[3].left)/2,(h[3].right+h[4].left)/2,(h[4].right+h[5].left)/2,page.width.toFloat())
        if(!edges.zipWithNext().all{(a,b)->b>a})return null
        val anchors=dates.findAll(raw).map{it.value}.distinct().flatMap { value ->
            search(value).filter{it.centerX()<edges[1]&&it.top>h.maxOf{r->r.bottom}}.map{value to it}
        }.distinctBy{(_,r)->r.top.roundToInt() to r.left.roundToInt()}.sortedBy{it.second.top}.toList()
        if(anchors.isEmpty())return null
        // Text-content bounds may cover an entire paragraph. Search gives precise word bounds;
        // text indices retrieve the original spelling without guessing proportional character widths.
        data class Word(val text:String,val bounds:RectF)
        val tokens=raw.split(Regex("\\s+")).filter{it.isNotBlank()}.distinct().sortedByDescending{it.length}
        require(tokens.size<=4096&&tokens.all{it.length<=2000}){"Statement page is too complex; export a named-column CSV"}
        val words=mutableListOf<Word>()
        fun covers(a:RectF,b:RectF)=a.left<=b.left+.4f&&a.right>=b.right-.4f&&a.top<=b.top+.4f&&a.bottom>=b.bottom-.4f
        for(token in tokens)for(match in page.searchText(token)) {
            val box=match.bounds.singleOrNull()?:continue
            if(words.any{covers(it.bounds,box)})continue
            val selected=page.selectContent(SelectionBoundary(match.textStartIndex),SelectionBoundary(match.textStartIndex+token.length))
            val original=selected?.selectedTextContents?.joinToString(""){it.text}?.trim().orEmpty().ifBlank{token}
            words+=Word(original,box)
        }
        val rects=words.map{it.bounds}
        fun field(column:Int,y:Float,height:Float):String {
            val left=edges[column];val right=edges[column+1]
            return words.filter{w-> val r=w.bounds
                r.height()<=height*1.8f&&abs(r.centerY()-y)<=height*.7f&&r.centerX()>=left&&r.centerX()<right
            }.sortedBy{it.bounds.left}.joinToString(" "){it.text}.replace(Regex("[\\r\\n\\t]+")," ").trim()
        }
        fun lineYs(from:Float,to:Float,height:Float):List<Float> {
            val values=rects.filter{it.height()<=height*2 && it.centerY()>=from&&it.centerY()<to}.map{it.centerY()}.sorted()
            val grouped=mutableListOf<Float>()
            for(y in values)if(grouped.isEmpty()||y-grouped.last()>height*.65f)grouped+=y
            return grouped
        }
        val rows=mutableListOf<List<String>>()
        fun description(y:Float,height:Float)=if(bkash)listOf(field(1,y,height),field(2,y,height)).filter{it.isNotBlank()}.joinToString(" · ") else field(1,y,height)
        fun reference(y:Float,height:Float)=if(bkash) "" else field(2,y,height)
        val first=anchors.first().second
        for(y in lineYs(h.maxOf{it.bottom}+first.height(),first.top-first.height()*.3f,first.height())) {
            val desc=description(y,first.height());val ref=reference(y,first.height())
            if(desc.isNotBlank()&&!furniture.containsMatchIn(desc))rows+=listOf("",desc,ref,"","","","")
        }
        for((i,anchor) in anchors.withIndex()) {
            val (date,box)=anchor;val height=box.height().coerceAtLeast(1f)
            val to=anchors.getOrNull(i+1)?.second?.top?.minus(height*.3f) ?: page.height.toFloat()
            val ys=lineYs(box.top-height*.2f,to,height).toMutableList()
            if(ys.none{abs(it-box.centerY())<height*.7f})ys.add(0,box.centerY())
            val kept=mutableListOf(box.centerY());var previous=box.centerY()
            for(y in ys.filter{it>box.centerY()+height*.7f}) {
                if(y-previous>height*2.6f)break
                previous=y
                if(furniture.containsMatchIn(description(y,height)))break
                kept+=y
            }
            val descriptions=kept.map{description(it,height)}
            val references=kept.map{reference(it,height)}
            val time=if(bkash)kept.asSequence().map{field(0,it,height)}.firstOrNull{it.matches(Regex("(?i)\\d{1,2}:\\d{2}(?::\\d{2})?\\s*(?:[AP]M)?"))} else null
            val trx=if(bkash)Regex("(?i)\\btrx\\s*id\\s*[:#]?\\s*([A-Z0-9]{8,})").find(kept.map{field(2,it,height)}.joinToString("\n"))?.groupValues?.get(1)?.uppercase().orEmpty() else references.first()
            val debit=field(3,box.centerY(),height);val credit=field(4,box.centerY(),height)
            val fee=if(bkash)field(5,box.centerY(),height) else ""
            val balance=field(if(bkash)6 else 5,box.centerY(),height)
            require(balance.isNotBlank()&&(debit.isNotBlank()||credit.isNotBlank()||descriptions.first().contains("balance",true))) {
                "Could not read ${account.label} amounts on page ${page.index+1}; use a text PDF or named-column CSV."
            }
            rows+=listOf(date+(time?.let{" $it"}?:""),descriptions.first(),trx,debit,credit,fee,balance)
            for(j in 1 until kept.size)if(descriptions[j].isNotBlank()||references[j].isNotBlank())
                rows+=listOf("",descriptions[j],references[j],"","","","")
        }
        val namesOut=listOf("Date","Description",if(bkash)"TrxID" else "Reference","Debit","Credit","Fee","Balance")
        return Table(namesOut,rows)
    }
}
