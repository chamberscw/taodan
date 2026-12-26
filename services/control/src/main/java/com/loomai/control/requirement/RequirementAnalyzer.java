package com.loomai.control.requirement;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic recognition summary for FR-01-01. This is not an LLM call:
 * it gives the console an immediate, reproducible scaffold which can later be
 * replaced by the model-assisted planner behind the same API contract.
 *
 * <p>Form recognition goes beyond the three original domains: the form title,
 * entity slug and field list are derived from the prompt itself, so a prompt
 * such as "做一个供应商信息管理，包含供应商编号、供应商名称和联系电话" yields a
 * supplier form with those exact fields instead of the generic 申请说明 scaffold.</p>
 */
@Component
public class RequirementAnalyzer {
    public record Candidate(String code, String question, String reason, int impactScore, List<String> options) {}

    /** A field recognised from the prompt: label stays verbatim, key/type are normalised for the IR. */
    public record FieldCandidate(String label, String key, String type, boolean required) {}

    // ---------------------------------------------------------------- dictionaries

    /** Ordered most-specific first so compound subjects (采购付款) win over 采购/付款. */
    private static final Map<String, String> SUBJECT_SLUGS = new LinkedHashMap<>();
    private static final List<String> DOMAIN_SUBJECTS = new ArrayList<>();
    private static final Set<String> GENERIC_SUBJECTS = Set.of(
            "申请", "登记", "信息", "表单", "管理", "系统", "录入", "采集", "记录", "流程", "审批", "入口");
    private static final List<String> SUBJECT_BLACKLIST = List.of(
            "需要", "必须", "进行", "支持", "实现", "提供", "负责", "通过", "提交", "处理", "系统", "功能",
            "模块", "页面", "应用", "表单", "管理", "登记", "录入", "采集", "记录", "操作", "查看", "统计",
            "自动", "根据", "如果", "可以", "不能", "是否", "以及", "并且", "或者", "包含", "包括", "我们",
            "你们", "他们", "这个", "那个", "在线", "简单", "普通", "基础", "通用", "日常", "内部", "外部",
            "工作", "数据", "信息", "内容", "流程", "审批", "申请", "的", "与", "和", "及", "或", "并", "而",
            "分级", "审核", "部门经理", "总经理", "财务", "法务", "专员", "经理");

    private static final Map<String, String> EXACT_KEYS = new LinkedHashMap<>();
    private static final Map<String, String> PREFIX_TOKENS = new LinkedHashMap<>();
    private static final Map<String, String> SUFFIX_TOKENS = new LinkedHashMap<>();
    private static final Map<String, String> CONTAINS_TOKENS = new LinkedHashMap<>();

    private static final List<String> KNOWN_FIELD_WORDS = List.of(
            "编号", "编码", "单号", "工号", "学号", "名称", "姓名", "名字", "标题", "数量", "金额", "价格", "单价",
            "总价", "费用", "预算", "成本", "日期", "时间", "部门", "备注", "说明", "描述", "原因", "事由", "用途",
            "附件", "发票", "文件", "图片", "电话", "手机", "邮箱", "地址", "型号", "规格", "品牌", "单位", "类型",
            "类别", "分类", "状态", "性别", "级别", "优先级", "联系人", "申请人", "负责人", "经办人", "审批人",
            "天数", "时长", "年龄", "库存", "重量", "面积", "内容", "详情", "意见", "职位", "岗位", "颜色", "来源",
            "渠道", "结果", "开始", "结束", "入职", "离职");

    private static final List<String> CLAUSE_BLACKLIST = List.of(
            "需要", "必须", "进行", "支持", "实现", "提供", "负责", "通过", "提交", "处理", "系统", "功能", "模块",
            "页面", "应用", "表单", "管理", "登记", "录入", "采集", "操作", "查看", "统计", "自动", "根据", "如果",
            "超过", "低于", "大于", "小于", "可以", "不能", "不要", "是否", "并且", "或者", "包含", "包括", "以及",
            "还有", "这个", "那个", "我们", "你们", "他们", "流程", "经理", "总经理", "部门经理");

    private static final List<String> STOP_LABELS = List.of(
            "表", "表单", "字段", "信息", "内容", "数据", "系统", "页面", "应用", "功能", "模块", "入口", "流程",
            "记录", "管理", "登记", "申请", "审批", "工作", "等", "项");

    private static final List<String> STRONG_MARKERS = List.of(
            "表单字段", "字段有", "字段为", "字段是", "字段：", "字段:", "字段", "包含", "包括", "含有",
            "录入", "采集", "填写", "记录", "含");
    private static final List<String> WEAK_MARKERS = List.of("需要", "要有", "带");

    private static final Pattern SUBJECT_PATTERN = Pattern.compile(
            "(?:创建|新建|做|搭建|开发|设计|生成|实现|制作)?\\s*(?:一个|一套|一份|个)?\\s*"
                    + "([\\u4e00-\\u9fa5A-Za-z0-9]{2,10}?)(?:信息)?"
                    + "(?:管理|登记表|登记|录入|申请单|申请|审批|台账|档案|记录表|记录|采集|统计)");

    static {
        // Subject -> English slug used for entity ids and generated artifact keys.
        putSubject("采购付款", "purchase_payment");
        putSubject("供应商", "supplier");
        putSubject("商品", "product");
        putSubject("产品", "product");
        putSubject("物品", "item");
        putSubject("物料", "material");
        putSubject("设备", "device");
        putSubject("报修", "repair");
        putSubject("维修", "repair");
        putSubject("库存", "stock");
        putSubject("员工", "employee");
        putSubject("入职", "onboarding");
        putSubject("离职", "resignation");
        putSubject("招聘", "recruitment");
        putSubject("培训", "training");
        putSubject("出差", "travel");
        putSubject("加班", "overtime");
        putSubject("合同", "contract");
        putSubject("订单", "order");
        putSubject("客户", "customer");
        putSubject("项目", "project");
        putSubject("车辆", "vehicle");
        putSubject("用车", "vehicle_use");
        putSubject("会议室", "meeting_room");
        putSubject("会议", "meeting");
        putSubject("课程", "course");
        putSubject("学生", "student");
        putSubject("图书", "book");
        putSubject("资产", "asset");
        putSubject("发票", "invoice");
        putSubject("印章", "seal");
        putSubject("档案", "archive");
        putSubject("会员", "member");
        putSubject("活动", "event");
        putSubject("投诉", "complaint");
        putSubject("工单", "ticket");
        putSubject("采购", "purchase");
        putSubject("付款", "payment");
        putSubject("报销", "expense");
        putSubject("费用", "expense");
        putSubject("请假", "leave");

        // Exact label -> field key.
        exact("编号", "code"); exact("编码", "code"); exact("单号", "no");
        exact("工号", "employeeNo"); exact("学号", "studentNo");
        exact("名称", "name"); exact("姓名", "name"); exact("名字", "name"); exact("标题", "title");
        exact("数量", "quantity"); exact("金额", "amount"); exact("价格", "price"); exact("单价", "unitPrice");
        exact("总价", "totalPrice"); exact("总金额", "totalAmount"); exact("费用", "fee"); exact("预算", "budget");
        exact("成本", "cost"); exact("日期", "date"); exact("时间", "time"); exact("开始日期", "startDate");
        exact("结束日期", "endDate"); exact("开始时间", "startTime"); exact("结束时间", "endTime");
        exact("出生日期", "birthDate"); exact("截止日期", "deadline"); exact("申请日期", "applyDate");
        exact("部门", "department"); exact("所属部门", "department");
        exact("申请人", "applicant"); exact("负责人", "owner"); exact("经办人", "handler"); exact("审批人", "approver");
        exact("提交人", "submitter"); exact("创建人", "creator"); exact("联系人", "contact");
        exact("联系电话", "contactPhone"); exact("电话", "phone"); exact("手机", "phone"); exact("手机号", "phone");
        exact("联系方式", "phone"); exact("邮箱", "email"); exact("电子邮箱", "email"); exact("地址", "address");
        exact("联系地址", "address"); exact("收货地址", "address");
        exact("备注", "remark"); exact("说明", "description"); exact("描述", "description");
        exact("申请说明", "reason"); exact("原因", "reason"); exact("事由", "reason"); exact("请假事由", "reason");
        exact("用途", "purpose"); exact("附件", "attachment"); exact("发票等附件", "attachment"); exact("发票", "attachment");
        exact("型号", "model"); exact("规格", "spec"); exact("品牌", "brand"); exact("单位", "unit");
        exact("类型", "type"); exact("类别", "category"); exact("分类", "category"); exact("状态", "status");
        exact("性别", "gender"); exact("级别", "level"); exact("优先级", "priority");
        exact("天数", "days"); exact("时长", "duration"); exact("年龄", "age"); exact("库存", "stock");
        exact("库存数量", "stockQuantity"); exact("颜色", "color"); exact("重量", "weight"); exact("面积", "area");
        exact("来源", "source"); exact("渠道", "channel"); exact("意见", "comment"); exact("职位", "position");
        exact("岗位", "position"); exact("内容", "content"); exact("详情", "detail"); exact("结果", "result");

        // Chinese prefix -> camelCase prefix for compound labels (商品编号 -> productCode).
        prefix("供应商", "supplier"); prefix("商品", "product"); prefix("产品", "product"); prefix("物品", "item");
        prefix("物料", "material"); prefix("设备", "device"); prefix("员工", "employee"); prefix("申请", "apply");
        prefix("项目", "project"); prefix("合同", "contract"); prefix("订单", "order"); prefix("客户", "customer");
        prefix("公司", "company"); prefix("采购", "purchase"); prefix("报销", "expense"); prefix("请假", "leave");
        prefix("发票", "invoice"); prefix("付款", "payment"); prefix("费用", "expense"); prefix("资产", "asset");
        prefix("车辆", "vehicle"); prefix("库存", "stock"); prefix("联系", "contact"); prefix("开始", "start");
        prefix("结束", "end"); prefix("出生", "birth"); prefix("截止", "deadline"); prefix("入职", "onboard");
        prefix("离职", "resign"); prefix("维修", "repair"); prefix("报修", "repair"); prefix("出差", "travel");
        prefix("培训", "training"); prefix("会议", "meeting"); prefix("批次", "batch"); prefix("会员", "member");
        prefix("活动", "event"); prefix("课程", "course"); prefix("学生", "student"); prefix("图书", "book");

        // Chinese suffix -> camelCase suffix (longest first: 优先级 before 级别, 联系人 before 人).
        suffix("优先级", "Priority"); suffix("联系人", "Contact"); suffix("申请人", "Applicant");
        suffix("负责人", "Owner"); suffix("经办人", "Handler"); suffix("审批人", "Approver");
        suffix("编号", "Code"); suffix("编码", "Code"); suffix("单号", "No"); suffix("名称", "Name");
        suffix("姓名", "Name"); suffix("名字", "Name"); suffix("标题", "Title"); suffix("数量", "Quantity");
        suffix("金额", "Amount"); suffix("价格", "Price"); suffix("单价", "UnitPrice"); suffix("总价", "TotalPrice");
        suffix("费用", "Fee"); suffix("预算", "Budget"); suffix("成本", "Cost"); suffix("日期", "Date");
        suffix("时间", "Time"); suffix("天数", "Days"); suffix("时长", "Duration"); suffix("年龄", "Age");
        suffix("电话", "Phone"); suffix("手机", "Phone"); suffix("邮箱", "Email"); suffix("地址", "Address");
        suffix("型号", "Model"); suffix("规格", "Spec"); suffix("品牌", "Brand"); suffix("单位", "Unit");
        suffix("类型", "Type"); suffix("类别", "Category"); suffix("分类", "Category"); suffix("状态", "Status");
        suffix("性别", "Gender"); suffix("级别", "Level"); suffix("职位", "Position"); suffix("岗位", "Position");
        suffix("部门", "Department"); suffix("原因", "Reason"); suffix("事由", "Reason"); suffix("说明", "Description");
        suffix("备注", "Remark"); suffix("描述", "Description"); suffix("内容", "Content"); suffix("意见", "Comment");
        suffix("附件", "Attachment"); suffix("文件", "File"); suffix("图片", "Image"); suffix("颜色", "Color");
        suffix("来源", "Source"); suffix("渠道", "Channel"); suffix("结果", "Result");

        // Fallback: any recognised keyword inside a label.
        contains("编号", "code"); contains("编码", "code"); contains("单号", "no"); contains("名称", "name");
        contains("姓名", "name"); contains("标题", "title"); contains("单价", "unitPrice"); contains("总价", "totalPrice");
        contains("金额", "amount"); contains("价格", "price"); contains("费用", "fee"); contains("预算", "budget");
        contains("成本", "cost"); contains("日期", "date"); contains("时间", "time"); contains("数量", "quantity");
        contains("天数", "days"); contains("时长", "duration"); contains("年龄", "age"); contains("库存", "stock");
        contains("附件", "attachment"); contains("文件", "file"); contains("图片", "image"); contains("备注", "remark");
        contains("说明", "description"); contains("描述", "description"); contains("原因", "reason");
        contains("事由", "reason"); contains("内容", "content"); contains("部门", "department");
        contains("电话", "phone"); contains("手机", "phone"); contains("邮箱", "email"); contains("地址", "address");
        contains("型号", "model"); contains("规格", "spec"); contains("品牌", "brand"); contains("类型", "type");
        contains("类别", "category"); contains("分类", "category"); contains("状态", "status"); contains("性别", "gender");
        contains("颜色", "color"); contains("重量", "weight"); contains("面积", "area"); contains("来源", "source");
        contains("渠道", "channel"); contains("意见", "comment"); contains("结果", "result");
    }

    private static void putSubject(String name, String slug) {
        SUBJECT_SLUGS.put(name, slug);
        DOMAIN_SUBJECTS.add(name);
    }
    private static void exact(String label, String key) { EXACT_KEYS.put(label, key); }
    private static void prefix(String label, String token) { PREFIX_TOKENS.put(label, token); }
    private static void suffix(String label, String token) { SUFFIX_TOKENS.put(label, token); }
    private static void contains(String label, String token) { CONTAINS_TOKENS.put(label, token); }

    // ---------------------------------------------------------------- goal / roles / forms

    public String goal(String sourceText) {
        String text = sourceText.strip();
        int cut = text.length();
        for (String stop : List.of("。", "\n", ". ")) {
            int i = text.indexOf(stop);
            if (i > 0 && i < cut) cut = i;
        }
        String goal = text.substring(0, cut).strip();
        return goal.length() > 120 ? goal.substring(0, 119) + "…" : (goal.isBlank() ? "待澄清的应用目标" : goal);
    }

    public List<String> roles(String text) {
        Set<String> roles = new LinkedHashSet<>();
        roles.add("申请人");
        if (text.contains("采购")) roles.add("采购专员");
        if (text.contains("部门经理") || text.contains("主管")) roles.add("部门经理");
        if (text.contains("总经理")) roles.add("总经理");
        if (text.contains("财务")) roles.add("财务专员");
        if (text.contains("法务")) roles.add("法务");
        if (roles.size() == 1) roles.add("审批人");
        return List.copyOf(roles);
    }

    public List<String> forms(String text) {
        return List.of(formTitle(text));
    }

    /** Human-readable form title derived from the prompt, e.g. 供应商信息表 / 采购付款申请. */
    public String formTitle(String text) {
        if (text.contains("采购") && text.contains("付款")) return "采购付款申请";
        if (text.contains("报销")) return "费用报销申请";
        if (text.contains("请假")) return "请假申请";
        String subject = subject(text);
        if (subject != null) return subject + formNoun(text);
        return "申请表单";
    }

    /** Lowercase ASCII slug used as entity id suffix and generated artifact key suffix. */
    public String entitySlug(String text) {
        if (text.contains("采购") && text.contains("付款")) return "purchase_payment";
        if (text.contains("报销")) return "expense";
        if (text.contains("请假")) return "leave";
        String subject = subject(text);
        if (subject != null) {
            String slug = slugFor(subject);
            if (slug != null) return slug;
        }
        for (String key : DOMAIN_SUBJECTS) {
            if (text.contains(key)) return SUBJECT_SLUGS.get(key);
        }
        return "application";
    }

    public List<String> processes(String text) {
        return text.contains("审批") ? List.of("提交 → 条件审批") : List.of("提交");
    }

    /** Scope "in" items derived from the prompt domain and recognised fields. */
    public List<String> scopeIn(String text) {
        List<FieldCandidate> fields = fields(text);
        String subject = subject(text);
        boolean leave = text.contains("请假");
        boolean money = isMoneyDomain(text, fields);
        boolean masterData = subject != null && isMasterDataSubject(subject) && !money && !leave;
        boolean approvalWord = text.contains("审批") || text.contains("审核") || text.contains("批准");
        List<String> items = new ArrayList<>();
        if (leave) {
            items.add("请假申请与提交");
            items.add("按确认规则进行审批");
            items.add("请假记录查询");
        } else if (money) {
            items.add("在线申请与提交");
            items.add("按确认规则进行审批");
            if (fields.stream().anyMatch(field -> "currency".equals(field.type()))) items.add("金额校验与阈值判断");
        } else if (masterData) {
            List<String> labels = fields.stream().map(FieldCandidate::label).limit(4).toList();
            items.add(subject + "信息登记与维护" + (labels.isEmpty() ? "" : "（" + String.join("、", labels) + "）"));
            items.add(subject + "信息查询与查看");
            if (approvalWord) items.add("按确认规则进行审批");
        } else {
            items.add("在线登记与提交");
            if (approvalWord) items.add("按确认规则进行审批");
            if (!fields.isEmpty()) items.add("表单字段校验");
        }
        return List.copyOf(items);
    }

    /**
     * Scope "out" items: explicit exclusions written in the prompt plus a
     * domain-appropriate boundary. "ERP 自动付款或外部写回" only applies to
     * payment/expense requirements; master data, leave and generic prompts get
     * their own boundary wording.
     */
    public List<String> scopeOut(String text) {
        List<String> items = new ArrayList<>();
        Matcher exclusion = Pattern.compile("(?:不包含|不包括|不涉及|不含|不做)([^。；;，,\\n]+)").matcher(text);
        boolean explicitExternal = false;
        StringBuilder remaining = new StringBuilder();
        int last = 0;
        while (exclusion.find()) {
            remaining.append(text, last, exclusion.start());
            last = exclusion.end();
            for (String part : exclusion.group(1).split("\\s*(?:、|，|,|/|以及|和|与|及)\\s*")) {
                String cleaned = part.strip();
                if (cleaned.isEmpty() || cleaned.length() > 30 || items.contains(cleaned)) continue;
                items.add(cleaned);
                if (containsAny(cleaned, "ERP", "外部", "同步", "写回", "付款")) explicitExternal = true;
            }
        }
        remaining.append(text.substring(last));
        String core = remaining.toString();
        List<FieldCandidate> fields = fields(core);
        String subject = subject(core);
        boolean leave = core.contains("请假");
        boolean money = isMoneyDomain(core, fields);
        boolean masterData = subject != null && isMasterDataSubject(subject) && !money && !leave;
        if (!explicitExternal) {
            if (money) items.add("ERP 自动付款或外部写回");
            else if (leave) items.add("考勤系统自动销假与外部同步");
            else if (masterData) items.add("外部系统的自动同步或写回");
            else items.add("外部系统自动写回");
        }
        if (!items.contains("未确认的自由脚本与自定义组件")) items.add("未确认的自由脚本与自定义组件");
        return List.copyOf(items);
    }

    private boolean isMoneyDomain(String text, List<FieldCandidate> fields) {
        return text.contains("金额") || text.contains("付款") || text.contains("报销") || text.contains("采购")
                || text.contains("费用") || text.contains("预算") || text.contains("价格") || text.contains("成本")
                || fields.stream().anyMatch(field -> "currency".equals(field.type()));
    }

    public List<String> rules(String text) {
        List<String> rules = new ArrayList<>();
        if (text.contains("金额") || text.contains("付款") || text.contains("报销")) {
            rules.add("金额/费用类申请按澄清确认的阈值进入审批");
        }
        if (text.contains("必填") || text.contains("必须")) rules.add("需求中明确写出的必填项不得省略");
        if (rules.isEmpty()) rules.add("具体规则需在澄清后确认");
        return List.copyOf(rules);
    }

    /**
     * At most three questions per round, ordered by launch impact. Questions are
     * selected from what the prompt actually says: a master-data prompt (供应商 /
     * 商品 / 设备 …) is asked about approval, numbering and required fields, a
     * leave prompt about leave units and proof attachments, and a payment prompt
     * about approval chain/threshold — skipping questions the prompt already
     * answers (for example explicit approvers or an explicit threshold).
     */
    public List<Candidate> candidates(String text) {
        List<FieldCandidate> fields = fields(text);
        String subject = subject(text);
        String entity = subject != null ? subject : "申请";
        boolean leave = text.contains("请假");
        boolean money = isMoneyDomain(text, fields);
        boolean approvalWord = text.contains("审批") || text.contains("审核") || text.contains("批准");
        boolean approvalDomain = approvalWord || text.contains("申请") || leave || money;
        boolean explicitRoles = containsAny(text, "部门经理", "主管", "总经理", "财务", "法务", "负责人", "经理");
        boolean explicitThreshold = text.matches(
                ".*(\\d[\\d,]*(?:\\.\\d+)?\\s*(?:元|万|块)|[零一二三四五六七八九十百千万]+\\s*(?:元|万)|阈值).*");
        boolean explicitAttachment = containsAny(text, "必须上传", "必须附", "附件必填", "不需要附件", "无需附件", "无需上传");
        boolean explicitNoApproval = containsAny(text, "无需审批", "不需要审批", "直接生效", "自动生效");
        boolean masterData = subject != null && isMasterDataSubject(subject) && !money && !leave;

        List<Candidate> candidates = new ArrayList<>();
        if (masterData) {
            if (approvalWord) {
                if (explicitRoles) candidates.add(approvalFallbackCandidate());
                else candidates.add(approvalChainCandidate(leave, money));
            } else {
                candidates.add(new Candidate("approval_required",
                        entity + "信息保存后是否需要审批才能生效？",
                        "决定是否生成审批流程与待办节点。", 90,
                        List.of("无需审批，保存即生效", "需要审批：由负责人审批", "需要审批：由部门经理审批", "不确定，按假设处理")));
            }
            boolean hasNumber = fields.stream().anyMatch(field -> field.label.matches(".*(编号|编码|单号|工号|学号).*")
                    || field.key.equals("code") || field.key.endsWith("Code") || field.key.endsWith("No"));
            if (hasNumber) {
                candidates.add(new Candidate("number_rule",
                        numberFieldLabel(fields) + "是否需要系统自动生成？",
                        "编号规则决定字段校验、默认值与重复控制。", 80,
                        List.of("系统自动生成流水号", "手工填写，仅要求唯一", "手工填写，不要求唯一", "不确定，按假设处理")));
            }
            candidates.add(requiredFieldsCandidate(fields, 70));
            String categoryLabel = categoryFieldLabel(fields);
            if (categoryLabel != null) {
                candidates.add(new Candidate("category_rule",
                        "「" + categoryLabel + "」的可选值如何确定？",
                        "决定下拉选项与数据口径。", 65,
                        List.of("按常用选项维护，后续可调整", "自由填写文本", "不确定，按假设处理")));
            }
            if (containsAny(text, "附件", "证照", "图片", "文件")
                    || fields.stream().anyMatch(field -> "attachment".equals(field.type()))) {
                candidates.add(new Candidate("attachment_required", entity + "是否需要上传证照或附件？",
                        "附件是否必填影响验收用例与数据模型。", 60,
                        List.of("必须上传", "可选", "不需要", "不确定，按假设处理")));
            }
            candidates.add(permissionScopeCandidate(entity, 50));
        } else if (!approvalDomain) {
            candidates.add(new Candidate("form_fields", "需要采集哪些信息？",
                    "决定表单字段与数据实体。", 90,
                    List.of("编号、名称、备注", "申请说明、金额", "不确定，按假设处理")));
            candidates.add(new Candidate("approval_required", "保存后是否需要审批才能生效？",
                    "决定是否生成审批流程与待办节点。", 80,
                    List.of("无需审批，保存即生效", "需要审批：由负责人审批", "需要审批：由部门经理审批", "不确定，按假设处理")));
            candidates.add(permissionScopeCandidate("数据", 60));
            if (!fields.isEmpty()) candidates.add(requiredFieldsCandidate(fields, 55));
        } else {
            if (!explicitNoApproval) {
                if (!explicitRoles) candidates.add(approvalChainCandidate(leave, money));
                else candidates.add(approvalFallbackCandidate());
            }
            if (money && !explicitThreshold) {
                candidates.add(new Candidate("approval_threshold", "金额达到多少时需要更高级别审批？",
                        "阈值决定网关条件与规则表边界测试。", 80,
                        List.of("10,000.00", "50,000.00", "100,000.00", "不确定，按假设处理")));
            } else if (money) {
                candidates.add(new Candidate("threshold_boundary", "金额恰好等于阈值时，是否需要更高级别审批？",
                        "决定网关条件的比较符（>= 或 >）与边界用例。", 80,
                        List.of("达到阈值即需上级审批（含等于）", "只有超过阈值才需上级审批", "不确定，按假设处理")));
            }
            if (leave) {
                candidates.add(new Candidate("leave_unit", "请假是否需要区分半天或小时？",
                        "决定请假天数的精度与校验规则。", 70,
                        List.of("按天（支持半天）", "按小时", "仅按整天", "不确定，按假设处理")));
            }
            if (!explicitAttachment && (money || leave || containsAny(text, "附件", "发票"))) {
                String question = leave ? "请假是否需要上传证明附件（如病假证明）？" : "申请是否必须上传发票等附件？";
                candidates.add(new Candidate("attachment_required", question,
                        "附件是否必填影响验收用例与数据模型。", 60,
                        List.of("必须上传", "可选", "不需要", "不确定，按假设处理")));
            }
            if (!fields.isEmpty()) candidates.add(requiredFieldsCandidate(fields, 60));
            if (candidates.isEmpty()) {
                candidates.add(new Candidate("form_fields", "需要采集哪些信息？",
                        "决定表单字段与数据实体。", 90,
                        List.of("编号、名称、备注", "申请说明、金额", "不确定，按假设处理")));
                candidates.add(new Candidate("approval_required", "保存后是否需要审批才能生效？",
                        "决定是否生成审批流程与待办节点。", 80,
                        List.of("无需审批，保存即生效", "需要审批：由负责人审批", "需要审批：由部门经理审批", "不确定，按假设处理")));
                candidates.add(permissionScopeCandidate("数据", 60));
            }
        }
        candidates.sort(java.util.Comparator.comparingInt(Candidate::impactScore).reversed());
        return candidates.stream().limit(3).toList();
    }

    private Candidate approvalChainCandidate(boolean leave, boolean money) {
        String middle = leave ? "部门经理 → 总经理（按请假天数）"
                : money ? "部门经理 → 总经理（按金额）" : "部门经理 → 总经理（分级审批）";
        return new Candidate("approval_chain", "哪些角色需要参与审批？",
                "审批角色决定流程节点、待办归属与发布验收。", 90,
                List.of("仅部门经理审批", middle, "提交后无需人工审批", "不确定，按假设处理"));
    }

    private Candidate approvalFallbackCandidate() {
        return new Candidate("approval_fallback", "审批被驳回后如何处理？",
                "决定驳回后的状态与申请人后续操作。", 80,
                List.of("退回申请人修改后重新提交", "直接终止申请", "退回后可撤回", "不确定，按假设处理"));
    }

    private Candidate permissionScopeCandidate(String entity, int impact) {
        return new Candidate("permission_scope", "谁可以查看和编辑" + entity + "？",
                "决定角色划分与权限策略。", impact,
                List.of("管理员可编辑，全员只读", "仅管理员可见和编辑", "所有人可查看和编辑", "不确定，按假设处理"));
    }

    private Candidate requiredFieldsCandidate(List<FieldCandidate> fields, int impact) {
        List<String> required = fields.stream().filter(FieldCandidate::required).map(FieldCandidate::label).toList();
        List<String> optional = fields.stream().filter(field -> !field.required()).map(FieldCandidate::label).toList();
        Set<String> options = new LinkedHashSet<>();
        if (required.isEmpty()) {
            options.add("全部可选");
        } else if (optional.isEmpty()) {
            options.add("全部字段必填");
            if (required.size() > 1) options.add("仅" + required.get(0) + "必填，其余可选");
        } else {
            options.add(String.join("、", required) + "必填，" + String.join("、", optional) + "可选");
            options.add("全部字段必填");
        }
        options.add("全部可选");
        options.add("不确定，按假设处理");
        return new Candidate("required_fields", "哪些字段必须填写？",
                "必填规则决定表单校验与提交阻断。", impact, List.copyOf(options));
    }

    private String numberFieldLabel(List<FieldCandidate> fields) {
        for (FieldCandidate field : fields) {
            if (field.label.matches(".*(编号|编码|单号|工号|学号).*") || field.key.equals("code")
                    || field.key.endsWith("Code") || field.key.endsWith("No")) return field.label;
        }
        return "编号";
    }

    private String categoryFieldLabel(List<FieldCandidate> fields) {
        for (FieldCandidate field : fields) {
            if (field.label.matches(".*(类型|类别|分类|状态|性别|级别).*")) return field.label;
        }
        return null;
    }

    private boolean containsAny(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }

    // ---------------------------------------------------------------- field recognition

    /**
     * Recognises form fields from the prompt. Explicit field enumerations
     * ("包含编号、名称和价格", "字段：…", "…两个字段", "商品管理：编号、名称") win;
     * otherwise a small domain preset or the original 申请说明/金额 scaffold is used.
     */
    public List<FieldCandidate> fields(String text) {
        List<String> explicit = explicitFieldLabels(text);
        List<FieldCandidate> result = new ArrayList<>();
        Set<String> usedKeys = new LinkedHashSet<>();
        if (!explicit.isEmpty()) {
            int ordinal = 0;
            for (String label : explicit) {
                ordinal++;
                String key = uniqueKey(fieldKey(label, ordinal), usedKeys);
                result.add(new FieldCandidate(label, key, fieldType(label), explicitRequired(label)));
            }
            return List.copyOf(result);
        }
        String subject = subject(text);
        if (text.contains("请假")) {
            addField(result, usedKeys, "请假类型", "leaveType", "text", true);
            addField(result, usedKeys, "开始日期", "startDate", "date", true);
            addField(result, usedKeys, "结束日期", "endDate", "date", true);
            addField(result, usedKeys, "请假天数", "leaveDays", "number", true);
            addField(result, usedKeys, "请假事由", "reason", "textarea", true);
            return List.copyOf(result);
        }
        if (subject != null && isMasterDataSubject(subject)) {
            addField(result, usedKeys, "编号", "code", "text", true);
            addField(result, usedKeys, "名称", "name", "text", true);
            addField(result, usedKeys, "备注", "remark", "textarea", false);
            return List.copyOf(result);
        }
        // Legacy application-form scaffold (also used when the prompt names no fields).
        addField(result, usedKeys, "申请说明", "reason", "textarea", true);
        if (text.contains("金额") || text.contains("付款") || text.contains("报销") || text.contains("采购")) {
            addField(result, usedKeys, "金额", "amount", "currency", true);
        }
        return List.copyOf(result);
    }

    private void addField(List<FieldCandidate> result, Set<String> usedKeys,
                          String label, String key, String type, boolean required) {
        String unique = uniqueKey(key, usedKeys);
        result.add(new FieldCandidate(label, unique, type, required));
    }

    private List<String> explicitFieldLabels(String text) {
        List<String> best = List.of();
        int bestScore = 0;
        int bestPos = Integer.MAX_VALUE;
        for (String marker : STRONG_MARKERS) {
            int from = 0;
            while (true) {
                int idx = text.indexOf(marker, from);
                if (idx < 0) break;
                List<String> labels = parseFieldList(sentenceTail(text, idx + marker.length()), false);
                if (labels.size() > bestScore || (labels.size() == bestScore && !labels.isEmpty() && idx < bestPos)) {
                    best = labels; bestScore = labels.size(); bestPos = idx;
                }
                from = idx + marker.length();
            }
        }
        for (String marker : WEAK_MARKERS) {
            int from = 0;
            while (true) {
                int idx = text.indexOf(marker, from);
                if (idx < 0) break;
                List<String> labels = parseFieldList(sentenceTail(text, idx + marker.length()), true);
                if (labels.size() > bestScore || (labels.size() == bestScore && !labels.isEmpty() && idx < bestPos)) {
                    best = labels; bestScore = labels.size(); bestPos = idx;
                }
                from = idx + marker.length();
            }
        }
        // "<list> 字段" / "<list> 两个字段" puts the enumeration before the word 字段.
        int fieldWord = text.indexOf("字段");
        if (fieldWord > 0) {
            String head = clauseBefore(text, fieldWord);
            head = head.replaceAll("(?:等)?(?:两|三|四|五|六|七|八|九|十|几)?个?$", "");
            List<String> labels = parseFieldList(head, true);
            if (labels.size() > bestScore) { best = labels; bestScore = labels.size(); }
        }
        // "商品管理：编号、名称、价格" / "请假申请：请假类型、开始日期…"
        int colon = firstColon(text);
        if (colon > 0) {
            String left = text.substring(0, colon);
            if (left.length() <= 24 && left.matches(".*(管理|表单|信息|登记|申请|台账|系统|录入|记录|档案).*")) {
                List<String> labels = parseFieldList(sentenceTail(text, colon + 1), true);
                if (labels.size() >= 2 && labels.size() > bestScore) { best = labels; bestScore = labels.size(); }
            }
        }
        // Comma-separated clause that is purely a field enumeration: "商品管理，编号和名称".
        for (String clause : text.split("[，,。；;\\n]")) {
            List<String> labels = parseFieldList(clause, true);
            if (labels.size() >= 2 && labels.size() > bestScore) { best = labels; bestScore = labels.size(); }
        }
        return best;
    }

    private List<String> parseFieldList(String segment, boolean requireKnownWord) {
        if (segment == null) return List.of();
        String cleaned = segment.strip();
        int cut = cleaned.length();
        for (String stop : List.of("。", "；", ";", "\n", ". ")) {
            int i = cleaned.indexOf(stop);
            if (i >= 0 && i < cut) cut = i;
        }
        cleaned = cleaned.substring(0, cut).strip();
        cleaned = cleaned.replaceAll("(?:等|等字段|等信息|等字段信息)$", "");
        cleaned = cleaned.replaceAll("(?:两|三|四|五|六|七|八|九|十|几)个?(?:字段|信息项|项)$", "");
        cleaned = cleaned.replaceAll("字段$", "");
        cleaned = cleaned.strip();
        if (cleaned.isEmpty()) return List.of();
        String[] parts = cleaned.split("\\s*(?:、|，|,|/|以及|和|与|及)\\s*");
        List<String> labels = new ArrayList<>();
        for (String part : parts) {
            String label = cleanLabel(part);
            if (plausibleFieldLabel(label, requireKnownWord) && !labels.contains(label)) labels.add(label);
        }
        return labels;
    }

    private String cleanLabel(String raw) {
        if (raw == null) return "";
        String s = raw.strip();
        s = s.replaceAll("^[\\s\"'“”‘’《》()（）\\[\\]【】]+", "");
        s = s.replaceAll("[\\s\"'“”‘’《》()（）\\[\\]【】。；;]+$", "");
        String previous;
        do {
            previous = s;
            s = s.replaceFirst("^(?:以及|还有|并且|而且|然后|同时|和|与|及|需要|必须|要|可以|可|应|应该|需|填写|录入|采集|输入|记录|包含|包括|含有|含|有|带|一个|两个|三个|的|为|是|：|:)+", "");
        } while (!s.equals(previous) && !s.isEmpty());
        s = s.replaceAll("(?:等字段|等信息|等|字段|信息项)$", "");
        return s.strip();
    }

    private boolean plausibleFieldLabel(String label, boolean requireKnownWord) {
        if (label.isEmpty() || label.length() > 16) return false;
        if (STOP_LABELS.contains(label)) return false;
        for (String bad : CLAUSE_BLACKLIST) if (label.contains(bad)) return false;
        if (label.endsWith("审批") || label.endsWith("申请") || label.endsWith("流程") || label.endsWith("管理")
                || label.endsWith("登记") || label.endsWith("录入") || label.endsWith("采集")) return false;
        if (requireKnownWord && !containsKnownFieldWord(label)) return false;
        return label.matches("[\\u4e00-\\u9fa5A-Za-z0-9_()（）\\-]+");
    }

    private boolean containsKnownFieldWord(String label) {
        for (String word : KNOWN_FIELD_WORDS) if (label.contains(word)) return true;
        return false;
    }

    private boolean explicitRequired(String label) {
        return !label.matches(".*(备注|说明|描述|附件|可选|选填).*");
    }

    private String fieldType(String label) {
        if (label.matches(".*(金额|价格|单价|总价|费用|预算|成本).*")) return "currency";
        if (label.matches(".*(数量|天数|时长|年龄|库存|次数|人数|重量|面积|百分比).*")) return "number";
        if (label.matches(".*(日期|时间).*")) return "date";
        if (label.equals("发票") || label.matches(".*(附件|文件|图片|照片).*")) return "attachment";
        if (label.matches(".*部门.*")) return "department";
        if (label.matches(".*(备注|说明|描述|原因|事由|用途|内容|详情).*")) return "textarea";
        if (label.matches(".*(申请人|负责人|经办人|审批人|提交人|创建人).*") && !label.contains("姓名")) return "user";
        return "text";
    }

    private String fieldKey(String label, int ordinal) {
        String exact = EXACT_KEYS.get(label);
        if (exact != null) return exact;
        for (Map.Entry<String, String> entry : SUFFIX_TOKENS.entrySet()) {
            String suffix = entry.getKey();
            if (label.length() > suffix.length() && label.endsWith(suffix)) {
                String prefix = label.substring(0, label.length() - suffix.length());
                String prefixToken = prefixToken(prefix);
                if (prefixToken != null) return prefixToken + entry.getValue();
                return lowerFirst(entry.getValue());
            }
        }
        for (Map.Entry<String, String> entry : CONTAINS_TOKENS.entrySet()) {
            if (label.contains(entry.getKey())) return entry.getValue();
        }
        String ascii = label.toLowerCase().replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (!ascii.isEmpty() && Character.isLetter(ascii.charAt(0))) return ascii;
        return "custom" + ordinal;
    }

    private String prefixToken(String prefix) {
        String exact = PREFIX_TOKENS.get(prefix);
        if (exact != null) return exact;
        String bestKey = null;
        for (String key : PREFIX_TOKENS.keySet()) {
            if (prefix.endsWith(key) && (bestKey == null || key.length() > bestKey.length())) bestKey = key;
        }
        return bestKey == null ? null : PREFIX_TOKENS.get(bestKey);
    }

    private String uniqueKey(String key, Set<String> used) {
        String candidate = key;
        int n = 2;
        while (!used.add(candidate)) {
            candidate = key + n;
            n++;
        }
        return candidate;
    }

    private String lowerFirst(String value) {
        return value.isEmpty() ? value : Character.toLowerCase(value.charAt(0)) + value.substring(1);
    }

    // ---------------------------------------------------------------- subject / title helpers

    private String subject(String text) {
        Matcher matcher = SUBJECT_PATTERN.matcher(text);
        while (matcher.find()) {
            String candidate = matcher.group(1).strip();
            candidate = candidate.replaceAll("^(?:做|创建|新建|搭建|开发|设计|生成|实现|制作|一个|一套|一份|个|简单的|简单|的)+", "").strip();
            if (validSubject(candidate)) return candidate;
        }
        for (String key : DOMAIN_SUBJECTS) {
            if (text.contains(key)) return key;
        }
        return null;
    }

    private boolean validSubject(String value) {
        if (value == null || value.length() < 2 || value.length() > 10) return false;
        if (GENERIC_SUBJECTS.contains(value)) return false;
        for (String bad : SUBJECT_BLACKLIST) if (value.contains(bad)) return false;
        return value.matches("[\\u4e00-\\u9fa5A-Za-z0-9]+");
    }

    private String formNoun(String text) {
        if (text.contains("报销") || text.contains("请假") || text.contains("付款") || text.contains("申请") || text.contains("审批")) return "申请";
        if (text.contains("登记") || text.contains("录入") || text.contains("采集")) return "登记表";
        if (text.contains("台账") || text.contains("记录")) return "记录表";
        if (text.contains("管理") || text.contains("信息") || text.contains("档案")) return "信息表";
        return "表单";
    }

    private String slugFor(String subject) {
        if (SUBJECT_SLUGS.containsKey(subject)) return SUBJECT_SLUGS.get(subject);
        for (Map.Entry<String, String> entry : SUBJECT_SLUGS.entrySet()) {
            if (!GENERIC_SUBJECTS.contains(entry.getKey()) && subject.contains(entry.getKey())) return entry.getValue();
        }
        return null;
    }

    private boolean isMasterDataSubject(String subject) {
        return !Set.of("采购", "付款", "报销", "费用", "请假", "采购付款").contains(subject);
    }

    private String sentenceTail(String text, int from) {
        if (from >= text.length()) return "";
        String tail = text.substring(from);
        int cut = tail.length();
        for (String stop : List.of("。", "；", ";", "\n", ". ")) {
            int i = tail.indexOf(stop);
            if (i >= 0 && i < cut) cut = i;
        }
        return tail.substring(0, cut);
    }

    private String clauseBefore(String text, int end) {
        int start = 0;
        for (String boundary : List.of("。", "；", ";", "\n", "，", ",")) {
            int i = text.lastIndexOf(boundary, end);
            if (i >= 0 && i + 1 > start) start = i + 1;
        }
        return text.substring(start, end);
    }

    private int firstColon(String text) {
        int cn = text.indexOf('：');
        int en = text.indexOf(':');
        if (cn < 0) return en;
        if (en < 0) return cn;
        return Math.min(cn, en);
    }
}
