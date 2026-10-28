"""Build the two project documents from maintained Markdown sources.

Run with the bundled Codex Python runtime. Rendering and visual QA are separate.
"""
from pathlib import Path
import re
import sys
from datetime import datetime, timezone

if 'codex-primary-runtime' not in str(Path(sys.executable)).lower():
    raise SystemExit('Use the bundled Codex Python executable for document authoring.')

from docx import Document
from docx.shared import Inches, Pt, RGBColor
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.table import WD_CELL_VERTICAL_ALIGNMENT
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.opc.constants import RELATIONSHIP_TYPE as RT

ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / 'docs'
OUTPUT = DOCS / 'word'
OUTPUT.mkdir(parents=True, exist_ok=True)

def font_style(style, size, bold=False):
    style.font.name = 'Arial'
    style.font.size = Pt(size)
    style.font.bold = bold
    style.font.color.rgb = RGBColor(0, 0, 0)
    rpr = style.element.get_or_add_rPr()
    fonts = rpr.find(qn('w:rFonts'))
    if fonts is None:
        fonts = OxmlElement('w:rFonts')
        rpr.insert(0, fonts)
    for name in ['ascii','hAnsi','eastAsia','cs']:
        fonts.set(qn('w:' + name), 'Arial')
    color = rpr.find(qn('w:color'))
    if color is not None:
        for name in ['themeColor','themeTint','themeShade']:
            color.attrib.pop(qn('w:' + name), None)

def create_document(subject):
    doc = Document()
    section = doc.sections[0]
    section.page_width = Inches(8.5)
    section.page_height = Inches(11)
    section.left_margin = section.right_margin = Inches(.8)
    section.top_margin = Inches(.72)
    section.bottom_margin = Inches(.72)
    section.footer_distance = Inches(.32)
    for name, size, bold in [('Normal',11,False),('Title',20,True),('Subtitle',11,False),('Heading 1',15,True),('Heading 2',12,True),('Heading 3',11,True),('List Bullet',11,False),('List Number',11,False)]:
        font_style(doc.styles[name],size,bold)
    normal = doc.styles['Normal'].paragraph_format
    normal.line_spacing = 1.12
    normal.space_after = Pt(6)
    normal.widow_control = True
    for name in ['Heading 1','Heading 2','Heading 3']:
        fmt = doc.styles[name].paragraph_format
        fmt.space_before = Pt(11)
        fmt.space_after = Pt(6)
        fmt.keep_with_next = True
        fmt.keep_together = True
    doc.styles['Title'].paragraph_format.space_after = Pt(9)
    doc.styles['Subtitle'].paragraph_format.space_after = Pt(12)
    for style in doc.styles:
        if style.type == 1:
            ppr = style.element.find(qn('w:pPr'))
            if ppr is not None:
                border = ppr.find(qn('w:pBdr'))
                if border is not None:
                    ppr.remove(border)
    footer = section.footer.paragraphs[0]
    footer.alignment = WD_ALIGN_PARAGRAPH.CENTER
    r = footer.add_run('Trang ')
    r.font.name = 'Arial'
    r.font.size = Pt(9)
    field = OxmlElement('w:fldSimple')
    field.set(qn('w:instr'),'PAGE')
    footer._p.append(field)
    doc.core_properties.title = subject
    doc.core_properties.subject = 'SE405 Edge AI squat project'
    doc.core_properties.author = 'Tôn Vĩnh Lộc; Đào Lê Bảo Ngọc; Dương Khánh Ngọc'
    doc.core_properties.keywords = 'SE405, SE400, squat, Android, Edge AI, B0, P1'
    doc.core_properties.created = datetime(2026,10,21,tzinfo=timezone.utc)
    doc.core_properties.modified = datetime(2026,10,21,tzinfo=timezone.utc)
    return doc

def hyperlink(paragraph, label, url):
    if not url.startswith(('https://','http://')):
        paragraph.add_run(label)
        return
    relation = paragraph.part.relate_to(url,RT.HYPERLINK,is_external=True)
    link = OxmlElement('w:hyperlink')
    link.set(qn('r:id'),relation)
    run = OxmlElement('w:r')
    props = OxmlElement('w:rPr')
    color = OxmlElement('w:color')
    color.set(qn('w:val'),'24527A')
    props.append(color)
    run.append(props)
    text = OxmlElement('w:t')
    text.text = label
    run.append(text)
    link.append(run)
    paragraph._p.append(link)

def inline(paragraph, text, base_size=None):
    pattern = r'(\*\*[^*]+\*\*|`[^`]+`|\[[^\]]+\]\([^)]+\))'
    for part in re.split(pattern,text):
        if not part:
            continue
        if part.startswith('['):
            match = re.match(r'\[([^\]]+)\]\(([^)]+)\)',part)
            hyperlink(paragraph,match.group(1),match.group(2))
            continue
        if part.startswith('**'):
            run = paragraph.add_run(part[2:-2])
            run.bold = True
        elif part.startswith('`'):
            run = paragraph.add_run(part[1:-1])
        else:
            run = paragraph.add_run(part)
        run.font.name = 'Arial'
        if base_size:
            run.font.size = Pt(base_size)

def heading_text(text):
    text = re.sub(r'\*\*|`','',text)
    return re.sub(r'[^\w\s]',' ',text,flags=re.UNICODE).strip()

def table_widths(headers):
    n=len(headers)
    if n==2:
        return [1.7,5.2]
    if n==3 and headers[0]=='Thành viên':
        return [2.05,1.0,3.85]
    if n==3 and headers[0]=='Mã':
        return [.55,3.4,2.95]
    if n==3:
        return [1.65,2.65,2.6]
    if n==4 and headers[0]=='Thành viên':
        return [1.55,.85,2.65,1.85]
    if n==5 and headers[0]=='Tuần':
        return [.65,1.55,1.56,1.56,1.58]
    return [6.9/n]*n

def add_table(doc, rows):
    headers=rows[0]
    if len(headers)==5 and headers[0]=='Mã':
        for row in rows[1:]:
            title=row[0]+' '+row[1]
            doc.add_heading(heading_text(title),level=2)
            inline(doc.add_paragraph(),'**Phân công:** '+row[2]+'. **Phụ thuộc:** '+row[3]+'.')
            inline(doc.add_paragraph(),'**Nghiệm thu:** '+row[4]+'.')
        return
    widths=table_widths(headers)
    table=doc.add_table(rows=0,cols=len(headers))
    table.autofit=False
    for col,width in zip(table.columns,widths):
        col.width=Inches(width)
    for idx,row in enumerate(rows):
        cells=table.add_row().cells
        for j,cell in enumerate(cells):
            cell.width=Inches(widths[j])
            cell.vertical_alignment=WD_CELL_VERTICAL_ALIGNMENT.CENTER
            tcpr=cell._tc.get_or_add_tcPr()
            margins=OxmlElement('w:tcMar')
            for side,value in [('top',75),('left',110),('bottom',75),('right',110)]:
                node=OxmlElement('w:'+side)
                node.set(qn('w:w'),str(value))
                node.set(qn('w:type'),'dxa')
                margins.append(node)
            tcpr.append(margins)
            borders=OxmlElement('w:tcBorders')
            for side in ['top','left','bottom','right']:
                border=OxmlElement('w:'+side)
                border.set(qn('w:val'),'single')
                border.set(qn('w:sz'),'4')
                border.set(qn('w:color'),'D9D9D9')
                borders.append(border)
            tcpr.append(borders)
            if idx==0:
                shade=OxmlElement('w:shd')
                shade.set(qn('w:fill'),'DCE6F1')
                tcpr.append(shade)
            paragraph=cell.paragraphs[0]
            paragraph.paragraph_format.space_after=Pt(0)
            paragraph.paragraph_format.line_spacing=1.07
            paragraph.paragraph_format.widow_control=True
            short_col=(headers[j] in ['MSSV','Mã','Tuần'])
            if short_col:
                paragraph.alignment=WD_ALIGN_PARAGRAPH.CENTER
            text=row[j] if j<len(row) else ''
            inline(paragraph,text,10 if len(headers)>=4 else 10.5)
            if idx==0:
                for run in paragraph.runs:
                    run.bold=True
                    run.font.color.rgb=RGBColor(0,0,0)
        props=table.rows[-1]._tr.get_or_add_trPr()
        no_split=OxmlElement('w:cantSplit')
        props.append(no_split)
        if idx==0:
            repeat=OxmlElement('w:tblHeader')
            props.append(repeat)
    after=doc.add_paragraph()
    after.paragraph_format.space_after=Pt(2)
    after.paragraph_format.space_before=Pt(0)
    after.paragraph_format.line_spacing=Pt(3)
    after.add_run().font.size=Pt(3)

def markdown(doc,path,skip_title=False):
    lines=path.read_text(encoding='utf-8').splitlines()
    i=0
    while i<len(lines):
        line=lines[i].strip()
        if not line:
            i+=1
            continue
        if line.startswith('|'):
            block=[]
            while i<len(lines) and lines[i].strip().startswith('|'):
                cells=[cell.strip() for cell in lines[i].strip().strip('|').split('|')]
                if not all(re.fullmatch(r':?-+:?',cell) for cell in cells):
                    block.append(cells)
                i+=1
            add_table(doc,block)
            continue
        if line.startswith('# '):
            if not skip_title:
                doc.add_paragraph(heading_text(line[2:]),style='Title')
            i+=1
            continue
        if line.startswith('## '):
            doc.add_heading(heading_text(line[3:]),level=1)
            i+=1
            continue
        if line.startswith('### '):
            doc.add_heading(heading_text(line[4:]),level=2)
            i+=1
            continue
        if line.startswith('- '):
            inline(doc.add_paragraph(style='List Bullet'),line[2:])
            i+=1
            continue
        match=re.match(r'^\d+\.\s+(.+)',line)
        if match:
            inline(doc.add_paragraph(style='List Number'),match.group(1))
            i+=1
            continue
        para_lines=[line]
        i+=1
        while i<len(lines) and lines[i].strip() and not re.match(r'^(#|\||- |\d+\. )',lines[i].strip()):
            para_lines.append(lines[i].strip())
            i+=1
        inline(doc.add_paragraph(),' '.join(para_lines))

def save_main():
    title='Đề cương dự án Android phân tích squat bằng Edge AI'
    doc=create_document(title)
    markdown(doc,DOCS/'01_DE_CUONG_DU_AN.md')
    doc.add_page_break()
    doc.add_heading('Nguồn tham khảo và tài liệu liên quan',level=1)
    markdown(doc,DOCS/'08_NGUON_THAM_KHAO.md',skip_title=True)
    path=OUTPUT/'DE_CUONG_DU_AN_EDGE_AI_SQUAT.docx'
    doc.save(path)
    return path

def save_assignment():
    title='Kế hoạch triển khai và phân công nhóm ba người'
    doc=create_document(title)
    doc.add_paragraph(title,style='Title')
    doc.add_paragraph('Dự án Android phân tích squat bằng Edge AI',style='Subtitle')
    markdown(doc,DOCS/'06_KE_HOACH_VA_PHAN_CONG.md',skip_title=True)
    doc.add_heading('Liên hệ với seminar SE400',level=1)
    inline(doc.add_paragraph(),'Vai trò kế thừa đặc tả SE400: Lộc phụ trách kiến trúc và tích hợp, Bảo Ngọc phụ trách phương pháp, Khánh Ngọc phụ trách trải nghiệm và dữ liệu. Bốn giai đoạn SE400 lần lượt cung cấp nền tảng, phân tích, thiết kế và thực nghiệm cho case squat. Kế hoạch ở đây phục vụ triển khai đồ án; lịch trình bày của SE400 và seminar AR của SE405 được quản lý riêng.')
    inline(doc.add_paragraph(),'Nguồn nội bộ: EDGE_AI_4_GIAI_DOAN/07_DAC_TA_CHUNG_VA_PHAN_CONG.md ngày 14/10/2026 và 00_BAT_DAU_TU_DAY.md ngày 20/10/2026. Xem tài liệu 07 trong docs để theo dõi tài sản dùng chung và đóng góp theo môn.')
    path=OUTPUT/'KE_HOACH_VA_PHAN_CONG_NHOM_3_NGUOI.docx'
    doc.save(path)
    return path

if __name__=='__main__':
    for output in [save_main(),save_assignment()]:
        print(str(output))
