-- a comment; with a semicolon
create table note (id integer, text varchar(50), primary key (id));
/* a block; comment */
insert into note (id, text) values (1, 'a;b');
